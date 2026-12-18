$ErrorActionPreference = 'Stop'
$archive = Join-Path $env:RUNNER_TEMP 'zig-windows-x86_64-0.13.0.zip'
Invoke-WebRequest -Uri 'https://ziglang.org/download/0.13.0/zig-windows-x86_64-0.13.0.zip' -OutFile $archive
if ((Get-FileHash -Algorithm SHA256 $archive).Hash -ne 'd859994725ef9402381e557c60bb57497215682e355204d754ee3df75ee3c158') {
    throw 'Unexpected Zig archive checksum'
}
tar.exe -xf $archive -C $env:RUNNER_TEMP
if ($LASTEXITCODE -ne 0) { throw 'Zig extraction failed' }
$bin = Join-Path $env:RUNNER_TEMP 'zig-windows-x86_64-0.13.0'
if ((& "$bin/zig.exe" version) -ne '0.13.0') { throw 'Unexpected Zig version' }
$bin | Out-File -FilePath $env:GITHUB_PATH -Encoding utf8 -Append
