<# : batch portion
@REM ----------------------------------------------------------------------------
@REM Licensed to the Apache Software Foundation (ASF) under one
@REM or more contributor license agreements.  See the NOTICE file
@REM distributed with this work for additional information
@REM regarding copyright ownership.  The ASF licenses this file
@REM to you under the Apache License, Version 2.0 (the
@REM "License"); you may not use this file except in compliance
@REM with the License.  You may obtain a copy of the License at
@REM
@REM    https://www.apache.org/licenses/LICENSE-2.0
@REM
@REM Unless required by applicable law or agreed to in writing,
@REM software distributed under the License is distributed on an
@REM "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
@REM KIND, either express or implied.  See the License for the
@REM specific language governing permissions and limitations
@REM under the License.
@REM ----------------------------------------------------------------------------

@REM ----------------------------------------------------------------------------
@REM Apache Maven Wrapper startup batch script, version 3.4.0.patch
@REM
@REM Optional ENV vars
@REM   MVNW_REPOURL - repo url base for downloading maven distribution
@REM   MVNW_USERNAME/MVNW_PASSWORD - user and password for downloading maven
@REM   https_proxy/http_proxy/no_proxy - proxy for downloading maven (the Windows proxy settings apply too)
@REM   JAVA_HOME - location of a JDK or JRE home dir (to download maven, a JDK is needed
@REM               unless .mvn/wrapper/maven-wrapper.jar exists)
@REM   MVNW_VERBOSE - true: enable verbose log; others: silence the output
@REM ----------------------------------------------------------------------------

@IF "%__MVNW_ARG0_NAME__%"=="" (SET __MVNW_ARG0_NAME__=%~nx0)
@SET __MVNW_CMD__=
@SET __MVNW_ERROR__=
@SET __MVNW_PSMODULEP_SAVE=%PSModulePath%
@SET PSModulePath=
@FOR /F "usebackq tokens=1* delims==" %%A IN (`powershell -noprofile "& {$scriptDir='%~dp0'; $script='%__MVNW_ARG0_NAME__%'; icm -ScriptBlock ([Scriptblock]::Create((Get-Content -Raw '%~f0'))) -NoNewScope}"`) DO @(
  IF "%%A"=="MVN_CMD" (set __MVNW_CMD__=%%B) ELSE IF "%%B"=="" (echo %%A) ELSE (echo %%A=%%B)
)
@SET PSModulePath=%__MVNW_PSMODULEP_SAVE%
@SET __MVNW_PSMODULEP_SAVE=
@SET __MVNW_ARG0_NAME__=
@SET MVNW_USERNAME=
@SET MVNW_PASSWORD=
@IF NOT "%__MVNW_CMD__%"=="" ("%__MVNW_CMD__%" %*)
@echo Cannot start maven from wrapper >&2 && exit /b 1
@GOTO :EOF
: end batch / begin powershell #>

$ErrorActionPreference = "Stop"
if ($env:MVNW_VERBOSE -eq "true") {
  $VerbosePreference = "Continue"
}

# calculate distributionUrl, requires .mvn/wrapper/maven-wrapper.properties
$distributionUrl = (Get-Content -Raw "$scriptDir/.mvn/wrapper/maven-wrapper.properties" | ConvertFrom-StringData).distributionUrl
if (!$distributionUrl) {
  Write-Error "cannot read distributionUrl property in $scriptDir/.mvn/wrapper/maven-wrapper.properties"
}

switch -wildcard -casesensitive ( $($distributionUrl -replace '^.*[\\/]','') ) {
  "maven-mvnd-*" {
    $USE_MVND = $true
    $distributionUrl = $distributionUrl -replace '-bin\.[^.]*$',"-windows-amd64.zip"
    $MVN_CMD = "mvnd.cmd"
    break
  }
  default {
    $USE_MVND = $false
    $MVN_CMD = $script -replace '^mvnw','mvn'
    break
  }
}

# apply MVNW_REPOURL and calculate MAVEN_HOME
# maven home pattern: ~/.m2/wrapper/dists/{apache-maven-<version>,maven-mvnd-<version>-<platform>}/<hash>
# a distributionUrl without scheme is a file path, relative to .mvn/wrapper like for the bin type (airtight setups)
$distributionIsLocal = $distributionUrl -notmatch '^[a-zA-Z][a-zA-Z0-9+.-]+:'
if ($distributionIsLocal) {
  $distributionUrl = [System.IO.Path]::GetFullPath([System.IO.Path]::Combine("$scriptDir/.mvn/wrapper", $distributionUrl))
}
$MVNW_REPO_PATTERN = if ($USE_MVND -eq $False) { "/org/apache/maven/" } else { "/maven/mvnd/" }
# only for URLs of the repository layout: other URLs are used as they are
if ($env:MVNW_REPOURL -and !$distributionIsLocal -and $distributionUrl.Contains($MVNW_REPO_PATTERN)) {
  $distributionUrl = "$env:MVNW_REPOURL$MVNW_REPO_PATTERN$($distributionUrl -replace "^.*$MVNW_REPO_PATTERN",'')"
}
$distributionUrlName = $distributionUrl -replace '^.*[\\/]',''
$distributionUrlNameMain = $distributionUrlName -replace '\.[^.]*$','' -replace '-bin$',''

$MAVEN_M2_PATH = "$HOME/.m2"
if ($env:MAVEN_USER_HOME) {
  $MAVEN_M2_PATH = "$env:MAVEN_USER_HOME"
}

if (-not (Test-Path -Path $MAVEN_M2_PATH)) {
    New-Item -Path $MAVEN_M2_PATH -ItemType Directory | Out-Null
}

# @(...)[0]: Target is $null (not a link, or the system profile under WOW64), a string or an array
$m2LinkTarget = @((Get-Item -Path $MAVEN_M2_PATH -Force).Target)[0]
if ($m2LinkTarget) {
  $MAVEN_WRAPPER_DISTS = "$m2LinkTarget/wrapper/dists"
} else {
  $MAVEN_WRAPPER_DISTS = "$MAVEN_M2_PATH/wrapper/dists"
}

$MAVEN_HOME_PARENT = "$MAVEN_WRAPPER_DISTS/$distributionUrlNameMain"
# hash like Java String::hashCode, the same as mvnw, so both share the installed distribution
$MAVEN_HOME_HASH = [uint32]0
foreach ($c in $distributionUrl.ToCharArray()) {
  $MAVEN_HOME_HASH = [uint32](([uint64]$MAVEN_HOME_HASH * 31 + [uint64][int]$c) % 4294967296)
}
$MAVEN_HOME_NAME = '{0:x}' -f $MAVEN_HOME_HASH
$MAVEN_HOME = "$MAVEN_HOME_PARENT/$MAVEN_HOME_NAME"

if (Test-Path -Path "$MAVEN_HOME" -PathType Container) {
  Write-Verbose "found existing MAVEN_HOME at $MAVEN_HOME"
  Write-Output "MVN_CMD=$MAVEN_HOME/bin/$MVN_CMD"
  exit $?
}

if (! $distributionUrlNameMain -or ($distributionUrlName -eq $distributionUrlNameMain)) {
  Write-Error "distributionUrl is not valid, must end with .zip, but found $distributionUrl"
}

# a checksum of the -bin.zip cannot match the platform specific mvnd zip that is downloaded instead
$wrapperProperties = Get-Content -Raw "$scriptDir/.mvn/wrapper/maven-wrapper.properties" | ConvertFrom-StringData
$distributionSha256Sum = $wrapperProperties.distributionSha256Sum
$distributionSha512Sum = $wrapperProperties.distributionSha512Sum
if (($distributionSha256Sum -or $distributionSha512Sum) -and $USE_MVND) {
  Write-Error "Checksum validation is not supported for maven-mvnd. `nPlease disable validation by removing 'distributionSha256Sum'/'distributionSha512Sum' from your maven-wrapper.properties."
}

$ignoredProperties = @('distributionBase', 'distributionPath', 'zipStoreBase', 'zipStorePath', 'alwaysDownload', 'alwaysUnpack') |
  Where-Object { $wrapperProperties.ContainsKey($_) }
if ($ignoredProperties) {
  Write-Warning "mvnw does not support these maven-wrapper.properties anymore, please remove them: $($ignoredProperties -join ' ')"
}

if ($env:JAVA_HOME) {
  $JAVACMD = "$env:JAVA_HOME/bin/java.exe"
  $JAVACCMD = "$env:JAVA_HOME/bin/javac.exe"
} else {
  $JAVACMD = (Get-Command java -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1).Path
  $JAVACCMD = (Get-Command javac -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1).Path
}
if (!$JAVACMD -or !(Get-Command $JAVACMD -ErrorAction SilentlyContinue)) {
  Write-Error "java was not found in JAVA_HOME nor in PATH, so mvnw cannot download Maven. Please install a JDK or JRE."
}

# Download and install with the same Java code for every wrapper type and OS: proxy, auth, checksum and
# unpack behave the same everywhere
Write-Verbose "Couldn't find MAVEN_HOME, downloading and installing it ..."
Write-Verbose "Downloading from: $distributionUrl"
$TMP_DOWNLOAD_DIR = $null
try {
  $wrapperJar = "$scriptDir/.mvn/wrapper/maven-wrapper.jar"
  if (Test-Path -Path $wrapperJar -PathType Leaf) {
    # bin type: the installer comes pre-built, java is enough
    # PSModulePath is cleared above, so Get-FileHash is not loaded on demand
    Import-Module $PSHOME\Modules\Microsoft.PowerShell.Utility -Function Get-FileHash
    foreach ($bits in @('256', '512')) {
      $expected = $wrapperProperties["wrapperSha${bits}Sum"]
      if ($expected -and ((Get-FileHash $wrapperJar -Algorithm "SHA$bits").Hash.ToLower() -ne $expected.ToLower())) {
        Write-Error "Error: Failed to validate Maven wrapper SHA-$bits, your Maven wrapper might be compromised.`nInvestigate, or replace $wrapperJar by running 'mvn wrapper:wrapper' and 'mvn wrapper:lockdown'.`nIf you updated the Maven wrapper, you need to update the specified wrapperSha${bits}Sum property."
      }
    }
    $installerClasspath = $wrapperJar
  } else {
    # only-script type: compile the installer source in .mvn/wrapper, which needs javac
    if (!$JAVACCMD -or !(Get-Command $JAVACCMD -ErrorAction SilentlyContinue)) {
      Write-Error "javac was not found in JAVA_HOME nor in PATH, so mvnw cannot download Maven. Please install a JDK."
    }
    $TMP_DOWNLOAD_DIR_HOLDER = New-TemporaryFile
    $TMP_DOWNLOAD_DIR = New-Item -Itemtype Directory -Path "$TMP_DOWNLOAD_DIR_HOLDER.dir"
    $TMP_DOWNLOAD_DIR_HOLDER.Delete() | Out-Null
    $javaSource = "$scriptDir/.mvn/wrapper/DistributionInstaller.java"
    & $JAVACCMD -d "$TMP_DOWNLOAD_DIR" $javaSource
    if ($LASTEXITCODE -ne 0) {
      Write-Error "Failed to compile DistributionInstaller.java"
    }
    $installerClasspath = "$TMP_DOWNLOAD_DIR"
  }
  # key=value, so they are never empty: Windows PowerShell drops empty arguments
  $installerArgs = @($distributionUrl, $MAVEN_HOME, $MVN_CMD, "3.4.0.patch",
    "distributionSha256Sum=$distributionSha256Sum", "distributionSha512Sum=$distributionSha512Sum")
  & $JAVACMD -cp $installerClasspath org.apache.maven.wrapper.DistributionInstaller @installerArgs
  if ($LASTEXITCODE -ne 0) {
    Write-Error "Failed to install the Maven distribution"
  }
} finally {
  if ($TMP_DOWNLOAD_DIR) {
    try { Remove-Item $TMP_DOWNLOAD_DIR -Recurse -Force | Out-Null }
    catch { Write-Warning "Cannot remove $TMP_DOWNLOAD_DIR" }
  }
}

Write-Output "MVN_CMD=$MAVEN_HOME/bin/$MVN_CMD"
