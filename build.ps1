[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$GameJar,
    [switch]$Test
)
$ErrorActionPreference = 'Stop'
$engine = (Resolve-Path -LiteralPath $GameJar).Path
if (!(Test-Path -LiteralPath $engine -PathType Leaf)) { throw 'Supply the local Mindustry game JAR.' }
$javac = (Get-Command javac -CommandType Application | Select-Object -First 1).Source
$jar = (Get-Command jar -CommandType Application | Select-Object -First 1).Source
$version = (Get-Content -Raw -LiteralPath "$PSScriptRoot/mod.json" -Encoding UTF8 | ConvertFrom-Json).version
$files = @(Get-ChildItem -Path "$PSScriptRoot/src/orbit/*.java" -File | Sort-Object Name | ForEach-Object FullName)
$classes = Join-Path $PSScriptRoot ("build/classes-" + [guid]::NewGuid().ToString('N'))
$dest = Join-Path $PSScriptRoot "build/Orbit-$version.jar"
New-Item -ItemType Directory -Path $classes -Force | Out-Null
& $javac --release 17 --limit-modules java.base -encoding UTF-8 -proc:none -cp $engine -d $classes $files
if ($LASTEXITCODE) { throw 'Java compilation failed.' }
& $jar --create --no-manifest --file $dest -C $classes orbit -C $PSScriptRoot mod.json -C $PSScriptRoot src
if ($LASTEXITCODE) { throw 'JAR packaging failed.' }
if ($Test) {
    $java = (Get-Command java -CommandType Application | Select-Object -First 1).Source
    $sep = [IO.Path]::PathSeparator
    $testDir = Join-Path $classes 'tests'
    $checks = @(Get-ChildItem -Path "$PSScriptRoot/tests/orbit/*.java" -File | ForEach-Object FullName)
    & $javac --release 17 --limit-modules java.base -encoding UTF-8 -proc:none -cp "$dest$sep$engine" -d $testDir $checks
    if ($LASTEXITCODE) { throw 'Test compilation failed.' }
    & $java --limit-modules java.base -cp "$testDir$sep$dest$sep$engine" orbit.NetworkTest
    if ($LASTEXITCODE) { throw 'Network checks failed.' }
}
Get-FileHash -Algorithm SHA256 -LiteralPath $dest
