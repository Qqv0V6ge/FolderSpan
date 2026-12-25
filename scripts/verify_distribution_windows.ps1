param(
    [Parameter(Mandatory)][ValidateSet('x64', 'arm64')][string]$Architecture,
    [string]$TargetVersion = '2.0.0',
    [string]$PreviousVersion = '1.0.1'
)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$root = Split-Path $PSScriptRoot -Parent
$results = New-Item -ItemType Directory -Force "$root/distribution-results"
$tempBase = if ($env:RUNNER_TEMP) { $env:RUNNER_TEMP } else { [System.IO.Path]::GetTempPath() }
$work = New-Item -ItemType Directory -Force (Join-Path $tempBase 'folderspan-distribution')
$releases = Get-Content "$root/packaging/releases.json" -Raw | ConvertFrom-Json
$targetRelease = $releases.$TargetVersion
$previousRelease = $releases.$PreviousVersion
if (!$targetRelease) { throw "Target version $TargetVersion not found in packaging/releases.json" }
if (!$previousRelease) { throw "Previous version $PreviousVersion not found in packaging/releases.json" }
$targetInstallVersion = if ($targetRelease.windows_install_version) { [string]$targetRelease.windows_install_version } else { $TargetVersion }
$previousInstallVersion = if ($previousRelease.windows_install_version) { [string]$previousRelease.windows_install_version } else { $PreviousVersion }

$report = [ordered]@{
    architecture = $Architecture
    target_version = $TargetVersion
    target_install_version = $targetInstallVersion
    previous_version = $PreviousVersion
    edition = 'pro'
    checks = @()
    scope = 'Installation, cross-version upgrade (1.0.1 standard -> 2.0.0 Pro), launch-window and uninstall smoke checks; not full feature certification'
}

function Assert-NativeExit([string]$Step) {
    if ($LASTEXITCODE -ne 0) { throw "$Step failed: exit $LASTEXITCODE" }
    $report.checks += $Step
}

function Download-Package([string]$Version, [string]$Kind) {
    $entry = $releases.$Version.$Kind
    if (!$entry) { throw "Release asset $Version.$Kind not found in packaging/releases.json" }
    $path = Join-Path $work $entry.name
    Invoke-WebRequest $entry.url -OutFile $path
    if ((Get-FileHash $path -Algorithm SHA256).Hash -ne $entry.sha256) { throw "Checksum mismatch: $($entry.name)" }
    $report.checks += "SHA256 $($entry.name)"
    return $path
}

function Test-Launch([string]$Executable, [string]$Label) {
    $before = @(Get-Process | Select-Object -ExpandProperty Id)
    $directory = Get-Item (Split-Path $Executable -Parent)
    $target = $directory.ResolveLinkTarget($true)
    $appRoot = $directory.FullName.TrimEnd('\') + '\'
    $resolvedRoot = $(if ($target) { $target.FullName } else { $directory.FullName }).TrimEnd('\') + '\'
    # A fresh Windows 11 runner otherwise shows a modal firewall prompt.
    # Explicitly deny inbound access for this smoke check; never allow a port or disable the firewall.
    $firewallName = "FolderSpan-validation-$Label"
    $null = New-NetFirewallRule -Name $firewallName -DisplayName $firewallName -Direction Inbound -Action Block -Program (Join-Path $appRoot (Split-Path $Executable -Leaf)) -Profile Any
    $process = Start-Process $Executable -PassThru -RedirectStandardOutput "$results/$Label-stdout.txt" -RedirectStandardError "$results/$Label-stderr.txt"
    try {
        $deadline = (Get-Date).AddSeconds(60)
        do {
            Start-Sleep -Milliseconds 500
            # The ARM64 launcher starts a Java child; its window does not belong to the launcher PID.
            $owned = @(Get-Process | Where-Object { $_.Id -notin $before -and $_.Path -and ($_.Path.StartsWith($appRoot, [StringComparison]::OrdinalIgnoreCase) -or $_.Path.StartsWith($resolvedRoot, [StringComparison]::OrdinalIgnoreCase)) })
            $windows = @($owned | Where-Object { $_.MainWindowHandle -ne 0 -and $_.Responding })
        } until ($windows.Count -gt 0 -or (Get-Date) -gt $deadline)
        if ($windows.Count -eq 0) { throw "$Label did not open a responding desktop window" }
        $report.checks += "$Label responding window: $($windows[0].MainWindowTitle)"
    } finally {
        Get-Process | Where-Object { $_.ProcessName -in @('FolderSpan', 'java', 'javaw') } |
            Select-Object Id, Path, SessionId, MainWindowHandle, MainWindowTitle, Responding |
            ConvertTo-Json -Depth 4 | Set-Content "$results/$Label-processes.json"
        Add-Type -AssemblyName System.Windows.Forms, System.Drawing
        $bounds = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
        $bitmap = [System.Drawing.Bitmap]::new($bounds.Width, $bounds.Height)
        $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
        try {
            $graphics.CopyFromScreen($bounds.Location, [System.Drawing.Point]::Empty, $bounds.Size)
            $bitmap.Save("$results/$Label.png")
        } finally { $graphics.Dispose(); $bitmap.Dispose() }
        $owned = @(Get-Process | Where-Object { $_.Id -notin $before -and $_.Path -and ($_.Path.StartsWith($appRoot, [StringComparison]::OrdinalIgnoreCase) -or $_.Path.StartsWith($resolvedRoot, [StringComparison]::OrdinalIgnoreCase)) })
        foreach ($child in $owned) {
            $null = $child.CloseMainWindow()
            if (!$child.WaitForExit(5000)) { Stop-Process -Id $child.Id -Force -ErrorAction SilentlyContinue }
        }
        if (!$process.HasExited) { Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue }
        Remove-NetFirewallRule -Name $firewallName
    }
}

function Invoke-Msi([string]$Operation, [string]$Package, [string]$Label) {
    $process = Start-Process msiexec.exe -ArgumentList @($Operation, "`"$Package`"", '/qn', '/norestart', '/L*v', "`"$results/$Label-msi.log`"") -Wait -PassThru
    if ($process.ExitCode -notin @(0, 3010)) { throw "$Label failed: MSI exit $($process.ExitCode)" }
    $report.checks += "$Label MSI exit $($process.ExitCode)"
}

function Get-InstalledApp {
    @(Get-ItemProperty 'HKLM:/SOFTWARE/Microsoft/Windows/CurrentVersion/Uninstall/*' -ErrorAction SilentlyContinue |
        Where-Object { $_.DisplayName -eq 'FolderSpan' })
}

function Assert-WinGetManifests {
    $wingetDir = "$root/packaging/winget"
    foreach ($file in @(
        'FolderSpan.FolderSpan.yaml',
        'FolderSpan.FolderSpan.installer.yaml',
        'FolderSpan.FolderSpan.locale.en-US.yaml',
        'FolderSpan.FolderSpan.locale.zh-CN.yaml'
    )) {
        if (!(Test-Path (Join-Path $wingetDir $file))) {
            throw "Missing WinGet manifest file: $file"
        }
    }
    $installerYaml = Get-Content (Join-Path $wingetDir 'FolderSpan.FolderSpan.installer.yaml') -Raw
    $x64Pro = $targetRelease.'windows-x64-pro-msi'
    $arm64Pro = $targetRelease.'windows-arm64-pro'
    foreach ($expected in @(
        "PackageVersion: $targetInstallVersion",
        $x64Pro.url,
        $x64Pro.sha256.ToUpperInvariant(),
        $arm64Pro.url,
        $arm64Pro.sha256.ToUpperInvariant(),
        $targetRelease.windows_msi_product_code,
        $targetRelease.windows_msi_upgrade_code
    )) {
        if (!$installerYaml.Contains($expected)) {
            throw "WinGet installer manifest missing expected value: $expected"
        }
    }
    $report.checks += "WinGet manifests aligned with v$TargetVersion Pro (x64 MSI + arm64 ZIP + en-US/zh-CN)"
}

try {
    if ($Architecture -eq 'x64') {
        Assert-WinGetManifests
        if (!(Get-Command winget -ErrorAction SilentlyContinue)) {
            Install-Module Microsoft.WinGet.Client -Repository PSGallery -Force -Scope CurrentUser
            Repair-WinGetPackageManager -AllUsers
        }
        winget --version
        winget validate --manifest "$root/packaging/winget" --disable-interactivity
        Assert-NativeExit 'winget validate'

        # Cross-version and edition transition smoke check:
        # 1.0.1 (standard MSI, DisplayVersion 1.0.1) -> 2.0.0 (Pro MSI, DisplayVersion 2.0.361).
        # Both MSIs share UpgradeCode {ADD48935-D0F8-3AAE-8594-602D7756ADCC} so Windows Installer
        # performs a single in-place major upgrade without leaving duplicate registrations.
        $old = Download-Package $PreviousVersion 'windows-x64'
        $current = Download-Package $TargetVersion 'windows-x64-pro-msi'
        $exe = "$env:ProgramFiles/FolderSpan/FolderSpan.exe"
        Invoke-Msi '/i' $old "install-$PreviousVersion"
        if ((Get-InstalledApp).DisplayVersion -ne $previousInstallVersion) {
            throw "Old MSI registry version mismatch (expected $previousInstallVersion)"
        }
        Test-Launch $exe "msi-$PreviousVersion"
        Invoke-Msi '/i' $current "upgrade-$TargetVersion-pro"
        $installed = @(Get-InstalledApp)
        if ($installed.Count -ne 1 -or $installed[0].DisplayVersion -ne $targetInstallVersion) {
            throw "Upgrade to $TargetVersion Pro ($targetInstallVersion) left an old or duplicate MSI registration"
        }
        Test-Launch $exe "msi-$TargetVersion-pro"
        Invoke-Msi '/x' $current "uninstall-$TargetVersion-pro"
        if ((Get-InstalledApp).Count -ne 0 -or (Test-Path $exe)) {
            throw 'MSI uninstall left application or registration behind'
        }

        # Chocolatey `folderspan` targets the v2.0.0 Pro x64 MSI (package version 2.0.0, MSI DisplayVersion 2.0.361).
        choco pack "$root/packaging/chocolatey/folderspan.nuspec" --output-directory "$work"
        Assert-NativeExit 'choco pack'
        Copy-Item "$work/folderspan.$TargetVersion.nupkg" $results
        # Build an unpublished old-version fixture (1.0.1) from the same wrapper to verify
        # Chocolatey upgrade orchestration across the 1.0.1 -> 2.0.0 Pro MSI transition.
        $oldFixture = "$work/chocolatey-old-fixture"
        if (Test-Path $oldFixture) { Remove-Item $oldFixture -Recurse -Force }
        Copy-Item "$root/packaging/chocolatey" $oldFixture -Recurse
        [xml]$oldSpec = Get-Content "$oldFixture/folderspan.nuspec" -Raw
        $oldSpec.package.metadata.version = $PreviousVersion
        $oldSpec.Save("$oldFixture/folderspan.nuspec")
        $newEntry = $targetRelease.'windows-x64-pro-msi'
        $oldEntry = $previousRelease.'windows-x64'
        $installScript = Get-Content "$oldFixture/tools/chocolateyInstall.ps1" -Raw
        $updatedScript = $installScript.Replace($newEntry.url, $oldEntry.url).Replace(
            $newEntry.sha256.ToUpperInvariant(),
            $oldEntry.sha256.ToUpperInvariant()
        )
        if ($updatedScript -eq $installScript) {
            throw "Chocolatey old-version fixture failed to rewrite installer URL/checksum from $TargetVersion Pro to $PreviousVersion"
        }
        $updatedScript | Set-Content "$oldFixture/tools/chocolateyInstall.ps1"
        choco pack "$oldFixture/folderspan.nuspec" --output-directory "$work"
        Assert-NativeExit "choco pack unpublished $PreviousVersion fixture"
        choco install folderspan --version $PreviousVersion --source "$work" --yes --no-progress --limit-output
        Assert-NativeExit "choco install $PreviousVersion"
        if ((Get-InstalledApp).DisplayVersion -ne $previousInstallVersion) {
            throw "Chocolatey old-version fixture did not install MSI version $previousInstallVersion"
        }
        Test-Launch $exe "chocolatey-$PreviousVersion"
        choco upgrade folderspan --version $TargetVersion --source "$work" --yes --no-progress --limit-output
        Assert-NativeExit "choco upgrade $TargetVersion"
        $installed = @(Get-InstalledApp)
        if ($installed.Count -ne 1 -or $installed[0].DisplayVersion -ne $targetInstallVersion) {
            throw "Chocolatey upgrade to $TargetVersion Pro ($targetInstallVersion) left an old or duplicate MSI registration"
        }
        Test-Launch $exe "chocolatey-$TargetVersion-pro"
        choco uninstall folderspan --yes --no-progress --limit-output
        Assert-NativeExit 'choco uninstall'
        if ((Get-InstalledApp).Count -ne 0 -or (Test-Path $exe)) {
            throw 'Chocolatey uninstall left application behind'
        }
    } else {
        # A real ARM64 runner verifies the Windows ARM64 Pro portable ZIP via Scoop; do not test under x64 emulation.
        $targetArm64 = $targetRelease.'windows-arm64-pro'
        $manifest = Get-Content "$root/packaging/scoop/bucket/folderspan.json" -Raw | ConvertFrom-Json
        if ($manifest.version -ne $TargetVersion -or
            $manifest.architecture.arm64.url -ne $targetArm64.url -or
            $manifest.architecture.arm64.hash -ne $targetArm64.sha256) {
            throw "Scoop manifest does not match releases.json $TargetVersion windows-arm64-pro"
        }
        $report.checks += "Scoop manifest aligned with v$TargetVersion Pro ARM64 ZIP"

        $env:SCOOP = "$work/scoop"
        git clone --depth 1 https://github.com/ScoopInstaller/Scoop.git "$env:SCOOP/apps/scoop/current"
        Assert-NativeExit 'clone official Scoop'
        foreach ($directory in @('shims', 'cache', 'buckets', 'persist')) {
            $null = New-Item -ItemType Directory -Force "$env:SCOOP/$directory"
        }
        $scoop = "$env:SCOOP/apps/scoop/current/bin/scoop.ps1"
        & $scoop bucket add main https://github.com/ScoopInstaller/Main.git
        Assert-NativeExit 'scoop main bucket'
        $bucket = New-Item -ItemType Directory -Force "$work/bucket-source/bucket"
        $repo = Split-Path $bucket -Parent

        # Cross-version and edition transition smoke check:
        # 1.0.1 (standard ARM64 ZIP) -> 2.0.0 (Pro ARM64 ZIP).
        $oldEntry = $previousRelease.'windows-arm64'
        $oldManifest = Get-Content "$root/packaging/scoop/bucket/folderspan.json" -Raw | ConvertFrom-Json
        $oldManifest.version = $PreviousVersion
        $oldManifest.architecture.arm64.url = $oldEntry.url
        $oldManifest.architecture.arm64.hash = $oldEntry.sha256
        $oldManifest | ConvertTo-Json -Depth 8 | Set-Content "$bucket/folderspan.json"
        git -C $repo init
        git -C $repo add bucket
        git -C $repo -c user.name=FolderSpan -c user.email=572169725@qq.com commit -m "Test fixture $PreviousVersion"
        Assert-NativeExit 'create local Scoop test bucket'
        $bucketUri = ([System.Uri]::new($repo + '/')).AbsoluteUri.TrimEnd('/')
        & $scoop bucket add folderspan-validation $bucketUri
        Assert-NativeExit 'scoop bucket add'
        & $scoop install folderspan-validation/folderspan
        Assert-NativeExit "scoop install $PreviousVersion"
        $exe = "$env:SCOOP/apps/folderspan/current/FolderSpan.exe"
        Test-Launch $exe "scoop-$PreviousVersion"

        $manifest | ConvertTo-Json -Depth 8 | Set-Content "$bucket/folderspan.json"
        git -C $repo add bucket
        git -C $repo -c user.name=FolderSpan -c user.email=572169725@qq.com commit -m "Test fixture $TargetVersion Pro"
        Assert-NativeExit 'update local Scoop test bucket'
        & $scoop update
        Assert-NativeExit 'scoop update buckets'
        & $scoop update folderspan
        Assert-NativeExit "scoop upgrade $TargetVersion"
        if (!(Test-Path "$env:SCOOP/apps/folderspan/$TargetVersion/FolderSpan.exe")) {
            throw "Scoop did not install version $TargetVersion"
        }
        Test-Launch $exe "scoop-$TargetVersion-pro"
        & $scoop uninstall folderspan
        Assert-NativeExit 'scoop uninstall'
        if (Test-Path "$env:SCOOP/apps/folderspan") {
            throw 'Scoop uninstall left application behind'
        }
    }
    $report.passed = $true
} catch {
    $report.passed = $false
    $report.error = $_.Exception.Message
    throw
} finally {
    $report | ConvertTo-Json -Depth 8 | Set-Content "$results/windows-$Architecture.json"
}
