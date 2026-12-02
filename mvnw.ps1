# Maven "wrapper" minimale: scarica Maven al primo avvio in %USERPROFILE%\.m2\wrapper e lo esegue.
# Uso: .\mvnw.cmd spring-boot:run   (non serve Maven installato, basta Java 17+)
$ErrorActionPreference = 'Stop'
$ver  = '3.9.11'
$base = Join-Path $env:USERPROFILE ".m2\wrapper\dists\apache-maven-$ver"
$mvn  = Join-Path $base "apache-maven-$ver\bin\mvn.cmd"

if (-not (Test-Path $mvn)) {
    New-Item -ItemType Directory -Force -Path $base | Out-Null
    $zip = Join-Path $base 'maven.zip'
    $url = "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/$ver/apache-maven-$ver-bin.zip"
    Write-Host "Scarico Maven $ver (solo la prima volta)..."
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    Invoke-WebRequest -Uri $url -OutFile $zip -UseBasicParsing
    Expand-Archive -Path $zip -DestinationPath $base -Force
    Remove-Item $zip
}

& $mvn @args
exit $LASTEXITCODE
