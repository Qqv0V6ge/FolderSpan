# Sources:
# https://docs.chocolatey.org/en-us/create/functions/install-chocolateypackage/
# https://docs.chocolatey.org/en-us/create/functions/get-osarchitecturewidth/
# https://learn.microsoft.com/en-us/windows/win32/msi/standard-installer-command-line-options
# https://learn.microsoft.com/en-us/windows/win32/msi/error-codes
$ErrorActionPreference = 'Stop'

# This package provides only the Windows x64 Pro MSI; no 32-bit fallback is supplied.
if ((Get-OSArchitectureWidth) -ne 64) {
  throw 'This FolderSpan package provides only the Windows x64 MSI.'
}

$packageArgs = @{
  packageName    = $env:ChocolateyPackageName
  fileType       = 'msi'
  url64bit       = 'https://github.com/Qqv0V6ge/FolderSpan/releases/download/v2.0.0/desktop-windows-x64-pro-FolderSpan-2.0.361.msi'
  checksum64     = 'D7C6EA6FB65EABD3277CD66FC8AA02B35F682568DD6A7FEE27E109D687F991C0'
  checksumType64 = 'sha256'
  silentArgs     = '/qn /norestart'
  validExitCodes = @(0, 3010, 1641)
}

# ALLUSERS=1 is authored in this MSI; let the MSI manage shortcuts and registration.
Install-ChocolateyPackage @packageArgs
