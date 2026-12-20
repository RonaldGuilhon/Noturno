$ErrorActionPreference = "Stop"
$desktopDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$srcDir = Join-Path $desktopDir "src\main\java"
$resources = Join-Path $desktopDir "src\main\resources"
$out = Join-Path $desktopDir "target\classes"

# O desktop usa JavaFX 8, que so existe no JDK 8 (JDK 17+ nao inclui JavaFX).
# Localiza um JDK 8 que tenha o jfxrt.jar; JAVA_HOME tem prioridade.
function Resolve-Jdk8 {
    $roots = @()
    if ($env:JAVA_HOME) { $roots += $env:JAVA_HOME }
    $roots += @(
        "C:\Program Files\Java",
        "C:\Program Files\Zulu",
        "C:\Program Files (x86)\Java",
        "C:\Program Files\Eclipse Adoptium"
    )
    foreach ($root in $roots) {
        $candidates = @()
        if (Test-Path $root) {
            if ((Split-Path $root -Leaf) -like "j*") { $candidates += $root }
            $candidates += (Get-ChildItem $root -Directory -ErrorAction SilentlyContinue |
                Where-Object { $_.Name -like "jdk1.8*" -or $_.Name -like "jdk-8*" -or $_.Name -like "*8u*" } |
                ForEach-Object { $_.FullName })
        } else {
            $candidates += $root
        }
        foreach ($candidate in $candidates) {
            $javac = Join-Path $candidate "bin\javac.exe"
            $jfx = Join-Path $candidate "jre\lib\ext\jfxrt.jar"
            if ((Test-Path $javac) -and (Test-Path $jfx)) { return $candidate }
        }
    }
    throw "JDK 8 com JavaFX (jfxrt.jar) nao encontrado. Defina JAVA_HOME para um JDK 8."
}

$jdk8 = Resolve-Jdk8
$javac = Join-Path $jdk8 "bin\javac.exe"
$java = Join-Path $jdk8 "bin\java.exe"

New-Item -ItemType Directory -Force -Path $out | Out-Null
Write-Host "Compilando desktop com $jdk8 ..."
$sources = (Get-ChildItem -Path $srcDir -Recurse -Filter *.java).FullName
& $javac -encoding UTF-8 -d $out $sources
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Copy-Item (Join-Path $resources "*") $out -Force -Recurse

Write-Host "Iniciando noturno Desktop..."
& $java -cp $out com.noturno.desktop.NoturnoDesktop
