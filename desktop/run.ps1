$ErrorActionPreference = "Stop"
$desktopDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$src = Join-Path $desktopDir "src\main\java\com\noturno\desktop\NoturnoDesktop.java"
$resources = Join-Path $desktopDir "src\main\resources"
$out = Join-Path $desktopDir "target\classes"

New-Item -ItemType Directory -Force -Path $out | Out-Null
Write-Host "Compilando desktop..."
javac -encoding UTF-8 -d $out $src
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Copy-Item (Join-Path $resources "style.css") (Join-Path $out "style.css") -Force

Write-Host "Iniciando noturno Desktop..."
java -cp $out com.noturno.desktop.NoturnoDesktop
