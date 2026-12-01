param([int]$Port = 8765, [switch]$Install, [switch]$BuildOnly)
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    if ($Install) { & (Join-Path $PSScriptRoot 'db/install.ps1') }
    $jdk = if ($env:LAB_JDK) { $env:LAB_JDK } else { 'C:\Program Files\Java\jdk-17' }
    $driverDir = if ($env:LAB_DRIVER_DIR) { $env:LAB_DRIVER_DIR } else {
        Join-Path $env:APPDATA 'DBeaverData\drivers\maven\maven-central\com.microsoft.sqlserver'
    }
    $jar = Join-Path $driverDir 'mssql-jdbc-13.4.0.jre11.jar'
    if (-not (Test-Path -LiteralPath $jar)) { throw "Set LAB_DRIVER_DIR to the folder containing $jar and its matching native authentication DLL." }
    $classes = Join-Path $PSScriptRoot 'build\classes'
    New-Item -ItemType Directory -Force $classes | Out-Null
    $sources = Get-ChildItem -LiteralPath 'src' -Filter '*.java' | Select-Object -ExpandProperty FullName
    & "$jdk\bin\javac.exe" -encoding UTF-8 --release 17 -d $classes $sources
    if ($LASTEXITCODE -ne 0) { throw 'Java compilation failed' }
    if (-not $BuildOnly) {
        $env:LAB_PORT = "$Port"
        & "$jdk\bin\java.exe" "-Djava.library.path=$driverDir" '-Dfile.encoding=UTF-8' -cp "$classes;$jar" Server
        if ($LASTEXITCODE -ne 0) { throw 'Java service exited with an error' }
    }
} finally { Pop-Location }
