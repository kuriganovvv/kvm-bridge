param(
    [string]$Port = 'COM13',
    [string]$PioEnv = 'esp32dev',
    [int]$Baud = 115200,
    [switch]$EraseAll
)
$ErrorActionPreference = 'Stop'

$pio = 'C:\Espressif\pio-venv\Scripts\pio.exe'
$py  = 'C:\Espressif\pio-venv\Scripts\python.exe'
$esptool = Join-Path $env:USERPROFILE '.platformio\packages\tool-esptoolpy\esptool.py'
$boot_app0 = Join-Path $env:USERPROFILE '.platformio\packages\framework-arduinoespressif32\tools\partitions\boot_app0.bin'

$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$build = Join-Path $here ".pio\build\$PioEnv"
$port = $Port
$baud = $Baud

Write-Host "Building profile: $PioEnv" -ForegroundColor Cyan
& $pio run -e $PioEnv
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$plans = @(
    @{ Baud = $baud;  Compress = $true },
    @{ Baud = 460800; Compress = $true },
    @{ Baud = $baud;  Compress = $false },
    @{ Baud = 57600;  Compress = $false }
)

$flashData = @(
    '0x1000',  (Join-Path $build 'bootloader.bin'),
    '0x8000',  (Join-Path $build 'partitions.bin'),
    '0xe000',  $boot_app0,
    '0x10000', (Join-Path $build 'firmware.bin')
)

function Wait-Port([string] $name, [int] $timeoutSec) {
    $sw = [Diagnostics.Stopwatch]::StartNew()
    while ($sw.Elapsed.TotalSeconds -lt $timeoutSec) {
        if ([System.IO.Ports.SerialPort]::GetPortNames() -contains $name) { return $true }
        Start-Sleep -Milliseconds 500
    }
    return $false
}

$attempt = 0
foreach ($plan in $plans) {
    $attempt++
    $argsForRun = @(
        '--chip', 'esp32',
        '--port', $port,
        '--baud', "$($plan.Baud)",
        '--before', 'no_reset',
        '--after', 'hard_reset',
        '--connect-attempts', '0',
        'write_flash'
    )
    if ($EraseAll) { $argsForRun += '--erase-all' }
    if ($plan.Compress) { $argsForRun += '-z' } else { $argsForRun += '--no-compress' }
    $argsForRun += $flashData

    Write-Host ''
    Write-Host "Attempt $attempt/$($plans.Count) on $port @ $($plan.Baud) compress=$($plan.Compress) eraseAll=$EraseAll" -ForegroundColor Yellow
    if (-not (Wait-Port $port 15)) {
        Write-Host "Port $port is not present - replug the board (try another USB port/cable)." -ForegroundColor Red
        continue
    }
    Write-Host 'Hold BOOT, tap EN, release BOOT ...' -ForegroundColor Yellow
    Write-Host ''
    & $py $esptool @argsForRun
    if ($LASTEXITCODE -eq 0) {
        Write-Host 'Flash OK' -ForegroundColor Green
        exit 0
    }
    Write-Host "Attempt $attempt failed (exit $LASTEXITCODE)." -ForegroundColor Red
    Start-Sleep -Seconds 2
}
exit 1
