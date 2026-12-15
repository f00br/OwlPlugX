param([Parameter(Mandatory)][string]$Msi,[Parameter(Mandatory)][string]$Destination,
      [string]$SevenZip="C:\Program Files\7-Zip\7z.exe")
$ErrorActionPreference="Stop"
$Msi=(Resolve-Path -LiteralPath $Msi).Path
$Destination=[IO.Path]::GetFullPath($Destination)
if(Test-Path (Join-Path $Destination "OwlPlugX")) {throw "Use a new destination"}
if((Get-FileHash $Msi).Hash -ne '8C6F42F3E91E11521CE4D832D10DCA32CB4E9542229A9CFBBF8710D5EBA0A7DC'){throw "Expected official OwlPlug 2.1.1 x64 MSI"}
$work=New-Item -ItemType Directory (Join-Path $env:TEMP ([guid]::NewGuid()))
Push-Location "$PSScriptRoot\.."
try {
  $jar="file3f94c3638fd03e429264787ac9364dac"
  & $SevenZip e $Msi $jar "-o$work"
  if($LASTEXITCODE){throw "MSI extraction failed"}
  $native="owlplug-host/src/main/resources"
  & $SevenZip e "$work\$jar" "BOOT-INF/lib/owlplug-host-2.1.1.jar" "-o$work"
  if($LASTEXITCODE){throw "Host jar missing"}
  & $SevenZip e "$work\owlplug-host-2.1.1.jar" "*win-x64*" "-o$work"
  if($LASTEXITCODE){throw "Native extraction failed"}
  $hashes=@{
    "owlplug-host-1.7.0-win-x64.dll"="2B31C560DF2A8A9023349D97905F06DB1254205F9C4605C8752E50FA2816B972"
    "owlplug-scanner-0.5.0-win-x64"="8E65C1E32A5D05A6BA0B765CE4B020F2699BF2BF94C656BDA4E4743D218011EB"
  }
  foreach($name in $hashes.Keys){
    if((Get-FileHash "$work\$name").Hash -ne $hashes[$name]){throw "Native hash mismatch"}
    Copy-Item "$work\$name" $native
  }
  & mvn.cmd -B -ntp clean install
  if($LASTEXITCODE){throw "Build or tests failed"}
  & mvn.cmd -B -ntp -pl owlplug-client package spring-boot:repackage -DskipTests
  if($LASTEXITCODE){throw "Repackage failed"}
  $inputDir=New-Item -ItemType Directory "$work\input"
  Copy-Item owlplug-client/target/owlplug-client-2.1.1.jar "$inputDir\owlplugx.jar"
  Copy-Item LICENSE,CONTRIBUTORS $inputDir
  & jpackage --type app-image --input $inputDir --dest $Destination --name OwlPlugX --main-jar owlplugx.jar --main-class org.springframework.boot.loader.launch.JarLauncher --icon build/resources/owlplug.ico --app-version 2.1.1 --java-options "--enable-native-access=ALL-UNNAMED"
  if($LASTEXITCODE){throw "Packaging failed"}
  '@start "" "%~dp0OwlPlugX\OwlPlugX.exe"' | Set-Content -Encoding ascii "$Destination\Start.cmd"
} finally { Pop-Location }
