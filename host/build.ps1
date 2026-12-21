$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$src  = Join-Path $root 'src\main\java'
$out  = Join-Path $root 'out'
$lib  = Join-Path $root 'lib'

$jars = Get-ChildItem -Path (Join-Path $lib '*.jar') -ErrorAction SilentlyContinue
if (-not $jars) {
    Write-Error "No JARs found in $lib. Expected jna, jna-platform and jSerialComm."
}
$cp = ($jars | ForEach-Object { $_.FullName }) -join ';'

if (Test-Path $out) {
    Remove-Item -Path $out -Recurse -Force
}
New-Item -ItemType Directory -Path $out | Out-Null

$files = Get-ChildItem -Path $src -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
if (-not $files) {
    Write-Error "No .java files under $src"
}

& javac -encoding UTF-8 --release 21 -cp $cp -d $out @files
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

Write-Host "Built $($files.Count) Java files -> $out"
