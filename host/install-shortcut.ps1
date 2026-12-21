$ErrorActionPreference = 'Stop'

$hostDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$run = Join-Path $hostDir 'run.ps1'
$ps = Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0\powershell.exe'
$icon = Join-Path $env:SystemRoot 'System32\shell32.dll,13'
$arguments = "-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$run`""

$shell = New-Object -ComObject WScript.Shell
$targets = @(
    [Environment]::GetFolderPath('Desktop'),
    [Environment]::GetFolderPath('Programs')
)

foreach ($dir in $targets) {
    $path = Join-Path $dir 'ESP32 KVM Bridge.lnk'
    $lnk = $shell.CreateShortcut($path)
    $lnk.TargetPath = $ps
    $lnk.Arguments = $arguments
    $lnk.WorkingDirectory = $hostDir
    $lnk.IconLocation = $icon
    $lnk.Description = 'ESP32 KVM Bridge — host A'
    $lnk.Save()
    Write-Host "Created $path"
}