$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$out  = Join-Path $root 'out'
$lib  = Join-Path $root 'lib'

if (-not (Test-Path (Join-Path $out 'kvm\Main.class'))) {
    Write-Host 'Not built yet - running build.ps1'
    & (Join-Path $root 'build.ps1')
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

$cp = (@((Join-Path $out '.')) + (Get-ChildItem -Path (Join-Path $lib '*.jar') | ForEach-Object { $_.FullName })) -join ';'

& java '-Dfile.encoding=UTF-8' '-Dstdout.encoding=UTF-8' '-Dstderr.encoding=UTF-8' -cp $cp kvm.Main @args
exit $LASTEXITCODE
