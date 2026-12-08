param([switch]$Test, [switch]$BuildOnly, [switch]$Benchmark, [int]$Samples = 30,
      [int]$Trials = 3, [string]$BenchmarkUrl = '', [string]$BenchmarkEnvironment = '')
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

# Prefer the project's portable JDK, then a configured Java 17+ installation.
$localJdk = Get-ChildItem -LiteralPath "$PSScriptRoot/.tools" -Directory -Filter 'jdk*' -ErrorAction SilentlyContinue | Where-Object { Test-Path (Join-Path $_.FullName 'bin/javac.exe') } | Select-Object -First 1
if ($localJdk) { $env:JAVA_HOME = $localJdk.FullName }
if (-not $env:JAVA_HOME -or -not (Test-Path "$env:JAVA_HOME/bin/javac.exe")) {
    throw 'Install a JDK 17 or newer and set JAVA_HOME to its directory. A Java 8 JRE cannot build this project.'
}

$maven = Get-Command mvn.cmd -ErrorAction SilentlyContinue
if ($maven) { $mavenPath = $maven.Source }
else {
    $cachedMaven = Get-ChildItem -LiteralPath "$env:USERPROFILE/.m2/wrapper/dists" -Filter mvn.cmd -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cachedMaven) { $mavenPath = $cachedMaven.FullName }
    else { throw 'Install Maven 3.6.3 or newer and add its bin folder to PATH.' }
}

if ($Benchmark) {
    $benchmarkArguments = @('-Dlink.benchmark=true', '-Dtest=BenchmarkTest', "-Dlink.samples=$Samples", "-Dlink.trials=$Trials")
    if ($BenchmarkUrl) {
        $benchmarkArguments += "-Dlink.server=$BenchmarkUrl"
        $benchmarkArguments += "-Dlink.environment=$BenchmarkEnvironment"
    }
    & $mavenPath @benchmarkArguments test
    exit $LASTEXITCODE
}
if ($Test) {
    if (-not (Get-Command node -ErrorAction SilentlyContinue)) { throw 'Install Node.js 22+ to run the browser client tests. Running the application itself only requires Java/Maven.' }
    & node --test src/test/js/chat-client.test.mjs
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    & $mavenPath test
    exit $LASTEXITCODE
}
& $mavenPath -q -DskipTests package
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
if ($BuildOnly) { exit 0 }
Write-Host ''
Write-Host 'Kalemny is starting. On this laptop, open http://localhost:8080' -ForegroundColor Green
Write-Host 'On phones, use http://YOUR-LAPTOP-WIFI-IP:8080 on the same Wi-Fi.'
Write-Host 'Press Ctrl+C to stop. Accounts and messages stay in the data folder.'
& "$env:JAVA_HOME/bin/java.exe" -jar target/kalemny-chat-1.0.0.jar
