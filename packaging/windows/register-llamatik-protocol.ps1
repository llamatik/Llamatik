<#
Registers llamatik:// links for the current user, for installs that did not do it themselves (the MSI made by
jpackage cannot register a URL protocol). Nothing here needs administrator rights: it writes to HKCU.

Usage:  powershell -ExecutionPolicy Bypass -File register-llamatik-protocol.ps1 [-ExePath "C:\path\to\Llamatik.exe"]
Remove: powershell -Command "Remove-Item -Recurse HKCU:\Software\Classes\llamatik"
#>
param(
    [string]$ExePath = (Join-Path $env:LOCALAPPDATA "Llamatik\Llamatik.exe")
)

if (-not (Test-Path $ExePath)) { throw "Llamatik was not found at $ExePath. Pass its location with -ExePath." }

$root = "HKCU:\Software\Classes\llamatik"
New-Item -Path $root -Force | Out-Null
Set-ItemProperty -Path $root -Name "(default)" -Value "URL:Llamatik"
New-ItemProperty -Path $root -Name "URL Protocol" -Value "" -Force | Out-Null
New-Item -Path "$root\shell\open\command" -Force | Out-Null
Set-ItemProperty -Path "$root\shell\open\command" -Name "(default)" -Value "`"$ExePath`" `"%1`""

Write-Host "llamatik:// links now open $ExePath"
