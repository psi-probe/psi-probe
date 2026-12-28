#!/bin/sh
# ----------------------------------------------------------------------------
# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements.  See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership.  The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License.  You may obtain a copy of the License at
#
#    https://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied.  See the License for the
# specific language governing permissions and limitations
# under the License.
# ----------------------------------------------------------------------------

# ----------------------------------------------------------------------------
# Apache Maven Wrapper startup batch script, version 3.4.0.patch
#
# Optional ENV vars
# -----------------
#   JAVA_HOME - location of a JDK or JRE home dir (to download maven, a JDK is needed
#               unless .mvn/wrapper/maven-wrapper.jar exists)
#   MVNW_REPOURL - repo url base for downloading maven distribution
#   MVNW_USERNAME/MVNW_PASSWORD - user and password for downloading maven
#   https_proxy/http_proxy/no_proxy - proxy for downloading maven (or -D proxy properties in JAVA_TOOL_OPTIONS)
#   MVNW_VERBOSE - true: enable verbose log; debug: trace the mvnw script; others: silence the output
# ----------------------------------------------------------------------------

set -euf
[ "${MVNW_VERBOSE-}" != debug ] || set -x

# OS specific support.
native_path() { printf %s\\n "$1"; }
case "$(uname)" in
CYGWIN* | MINGW*)
  [ -z "${JAVA_HOME-}" ] || JAVA_HOME="$(cygpath --unix "$JAVA_HOME")"
  native_path() { cygpath --path --windows "$1"; }
  ;;
esac

# set JAVACMD and JAVACCMD; with "javac" as argument javac must exist too
set_java_home() {
  # For Cygwin and MinGW, ensure paths are in Unix format before anything is touched
  if [ -n "${JAVA_HOME-}" ]; then
    if [ -x "$JAVA_HOME/jre/sh/java" ]; then
      # IBM's JDK on AIX uses strange locations for the executables
      JAVACMD="$JAVA_HOME/jre/sh/java"
      JAVACCMD="$JAVA_HOME/jre/sh/javac"
    else
      JAVACMD="$JAVA_HOME/bin/java"
      JAVACCMD="$JAVA_HOME/bin/javac"

      if [ ! -x "$JAVACMD" ] || { [ "${1-}" = javac ] && [ ! -x "$JAVACCMD" ]; }; then
        echo "The JAVA_HOME environment variable is not defined correctly, so mvnw cannot run." >&2
        echo "JAVA_HOME is set to \"$JAVA_HOME\", but \"\$JAVA_HOME/bin/java${1:+\" or \"\$JAVA_HOME/bin/$1}\" does not exist." >&2
        return 1
      fi
    fi
  else
    JAVACMD="$(
      'set' +e
      'unset' -f command 2>/dev/null
      'command' -v java
    )" || :
    JAVACCMD="$(
      'set' +e
      'unset' -f command 2>/dev/null
      'command' -v javac
    )" || :

    if [ ! -x "${JAVACMD-}" ] || { [ "${1-}" = javac ] && [ ! -x "${JAVACCMD-}" ]; }; then
      echo "The java${1:+/$1} command does not exist in PATH nor is JAVA_HOME set, so mvnw cannot run." >&2
      return 1
    fi
  fi
}

# hash string like Java String::hashCode
hash_string() {
  str="${1:-}" h=0
  # printable ASCII from 32, so that the code of a character is the length of its prefix + 32,
  # without forking a subshell per character (slow where antivirus scans every process start)
  ascii=' !"#$%&'"'"'()*+,-./0123456789:;<=>?@ABCDEFGHIJKLMNOPQRSTUVWXYZ[\]^_`abcdefghijklmnopqrstuvwxyz{|}~'
  while [ -n "$str" ]; do
    char="${str%"${str#?}"}"
    prefix="${ascii%%"$char"*}"
    if [ "$prefix" != "$ascii" ]; then
      code=$((${#prefix} + 32))
    else
      code=$(LC_CTYPE=C printf %d "'$char")
    fi
    h=$(((h * 31 + code) % 4294967296))
    str="${str#?}"
  done
  printf %x\\n $h
}

verbose() { :; }
[ "${MVNW_VERBOSE-}" != true ] || verbose() { printf %s\\n "${1-}"; }

die() {
  printf %s\\n "$1" >&2
  exit 1
}

trim() {
  # MWRAPPER-139:
  #   Trims trailing and leading whitespace, carriage returns, tabs, and linefeeds.
  #   Needed for removing poorly interpreted newline sequences when running in more
  #   exotic environments such as mingw bash on Windows.
  # Also drops java.util.Properties escapes (https\://...), as written by Properties.store.
  printf "%s" "${1}" | tr -d '[:space:]' | sed 's/\\\(.\)/\1/g'
}

scriptDir="$(dirname "$0")"
scriptName="$(basename "$0")"

# parse distributionUrl and the optional checksums, requires .mvn/wrapper/maven-wrapper.properties
while IFS="=" read -r key value; do
  key=$(trim "${key-}")
  case "$key" in
  distributionUrl) distributionUrl=$(trim "${value-}") ;;
  distributionSha256Sum) distributionSha256Sum=$(trim "${value-}") ;;
  distributionSha512Sum) distributionSha512Sum=$(trim "${value-}") ;;
  wrapperSha256Sum) wrapperSha256Sum=$(trim "${value-}") ;;
  wrapperSha512Sum) wrapperSha512Sum=$(trim "${value-}") ;;
  distributionBase | distributionPath | zipStoreBase | zipStorePath | alwaysDownload | alwaysUnpack)
    ignoredProperties="${ignoredProperties-} $key"
    ;;
  esac
done <"$scriptDir/.mvn/wrapper/maven-wrapper.properties"
[ -n "${distributionUrl-}" ] || die "cannot read distributionUrl property in $scriptDir/.mvn/wrapper/maven-wrapper.properties"

case "${distributionUrl##*/}" in
maven-mvnd-*bin.*)
  MVN_CMD=mvnd.sh _MVNW_REPO_PATTERN=/maven/mvnd/
  case "${PROCESSOR_ARCHITECTURE-}${PROCESSOR_ARCHITEW6432-}:$(uname -a)" in
  *AMD64:CYGWIN* | *AMD64:MINGW*) distributionPlatform=windows-amd64 ;;
  :Darwin*x86_64) distributionPlatform=darwin-amd64 ;;
  :Darwin*arm64) distributionPlatform=darwin-aarch64 ;;
  :Linux*x86_64*) distributionPlatform=linux-amd64 ;;
  *)
    echo "Cannot detect native platform for mvnd on $(uname)-$(uname -m), use pure java version" >&2
    distributionPlatform=linux-amd64
    ;;
  esac
  distributionUrl="${distributionUrl%-bin.*}-$distributionPlatform.zip"
  ;;
maven-mvnd-*) MVN_CMD=mvnd.sh _MVNW_REPO_PATTERN=/maven/mvnd/ ;;
*) MVN_CMD="mvn${scriptName#mvnw}" _MVNW_REPO_PATTERN=/org/apache/maven/ ;;
esac

# apply MVNW_REPOURL and calculate MAVEN_HOME
# maven home pattern: ~/.m2/wrapper/dists/{apache-maven-<version>,maven-mvnd-<version>-<platform>}/<hash>
# a distributionUrl without scheme is a file path, relative to .mvn/wrapper like for the bin type (airtight setups)
case "$distributionUrl" in
*://* | file:*)
  # only for URLs of the repository layout: other URLs are used as they are
  case "$distributionUrl" in
  *"$_MVNW_REPO_PATTERN"*)
    [ -z "${MVNW_REPOURL-}" ] || distributionUrl="$MVNW_REPOURL$_MVNW_REPO_PATTERN${distributionUrl#*"$_MVNW_REPO_PATTERN"}"
    ;;
  esac
  installerUrl="$distributionUrl"
  ;;
/* | [A-Za-z]:[\\/]*) installerUrl="$(native_path "$distributionUrl")" ;;
*)
  distributionUrl="$(cd "$scriptDir/.mvn/wrapper" && pwd)/$distributionUrl"
  installerUrl="$(native_path "$distributionUrl")"
  ;;
esac
distributionUrlName="${distributionUrl##*/}"
distributionUrlNameMain="${distributionUrlName%.*}"
distributionUrlNameMain="${distributionUrlNameMain%-bin}"
MAVEN_USER_HOME="${MAVEN_USER_HOME:-${HOME}/.m2}"
MAVEN_HOME="${MAVEN_USER_HOME}/wrapper/dists/${distributionUrlNameMain-}/$(hash_string "$distributionUrl")"

exec_maven() {
  unset MVNW_VERBOSE MVNW_USERNAME MVNW_PASSWORD || :
  exec "$MAVEN_HOME/bin/$MVN_CMD" "$@" || die "cannot exec $MAVEN_HOME/bin/$MVN_CMD"
}

if [ -d "$MAVEN_HOME" ]; then
  verbose "found existing MAVEN_HOME at $MAVEN_HOME"
  exec_maven "$@"
fi

case "${distributionUrl-}" in
*?.zip) ;;
*) die "distributionUrl is not valid, must end with .zip, but found '${distributionUrl-}'" ;;
esac

# a checksum of the -bin.zip cannot match the platform specific mvnd zip that is downloaded instead
if [ -n "${distributionSha256Sum-}${distributionSha512Sum-}" ] && [ "$MVN_CMD" = mvnd.sh ]; then
  echo "Checksum validation is not supported for maven-mvnd." >&2
  echo "Please disable validation by removing 'distributionSha256Sum'/'distributionSha512Sum' from your maven-wrapper.properties." >&2
  exit 1
fi

[ -z "${ignoredProperties-}" ] \
  || echo "Warning: mvnw does not support these maven-wrapper.properties anymore, please remove them:${ignoredProperties}" >&2

# verify_wrapper_sum <bits> <expected sum> <property name>
verify_wrapper_sum() {
  [ -n "$2" ] || return 0
  wrapperShaResult=false
  if command -v "sha$1sum" >/dev/null; then
    if echo "$2  $wrapperJar" | "sha$1sum" -c --strict - >/dev/null 2>&1; then
      wrapperShaResult=true
    fi
  elif command -v shasum >/dev/null; then
    if echo "$2  $wrapperJar" | shasum -a "$1" -c >/dev/null 2>&1; then
      wrapperShaResult=true
    fi
  else
    echo "Checksum validation was requested but neither 'sha$1sum' or 'shasum' are available." >&2
    echo "Please install either command, or disable validation by removing '$3' from your maven-wrapper.properties." >&2
    exit 1
  fi
  if [ $wrapperShaResult = false ]; then
    echo "Error: Failed to validate Maven wrapper SHA-$1, your Maven wrapper might be compromised." >&2
    echo "Investigate, or replace $wrapperJar by running 'mvn wrapper:wrapper' and 'mvn wrapper:lockdown'." >&2
    echo "If you updated the Maven wrapper, you need to update the specified $3 property." >&2
    exit 1
  fi
}

# Download and install with the same Java code for every wrapper type and OS: proxy, auth, checksum and
# unpack behave the same everywhere, with no need for wget, curl, unzip or sha256sum
verbose "Couldn't find MAVEN_HOME, downloading and installing it ..."
verbose "Downloading from: $distributionUrl"
clean() { :; }
wrapperJar="$scriptDir/.mvn/wrapper/maven-wrapper.jar"
if [ -f "$wrapperJar" ]; then
  # bin type: the installer comes pre-built, java is enough
  set_java_home || exit 1
  verify_wrapper_sum 256 "${wrapperSha256Sum-}" wrapperSha256Sum
  verify_wrapper_sum 512 "${wrapperSha512Sum-}" wrapperSha512Sum
  installerClasspath="$wrapperJar"
else
  # only-script type: compile the installer source in .mvn/wrapper, which needs javac
  set_java_home javac || exit 1
  if TMP_DOWNLOAD_DIR="$(mktemp -d)" && [ -d "$TMP_DOWNLOAD_DIR" ]; then
    clean() { rm -rf -- "$TMP_DOWNLOAD_DIR"; }
    trap clean HUP INT TERM EXIT
  else
    die "cannot create temp dir"
  fi
  javaSource="$scriptDir/.mvn/wrapper/DistributionInstaller.java"
  # For Cygwin/MinGW, switch paths to Windows format before running javac and java
  verbose " - Compiling DistributionInstaller.java ..."
  "$(native_path "$JAVACCMD")" -d "$(native_path "$TMP_DOWNLOAD_DIR")" "$(native_path "$javaSource")" \
    || die "Failed to compile DistributionInstaller.java"
  installerClasspath="$TMP_DOWNLOAD_DIR"
fi
"$(native_path "$JAVACMD")" -cp "$(native_path "$installerClasspath")" org.apache.maven.wrapper.DistributionInstaller \
  "$installerUrl" "$(native_path "$MAVEN_HOME")" "$MVN_CMD" "3.4.0.patch" \
  "distributionSha256Sum=${distributionSha256Sum-}" "distributionSha512Sum=${distributionSha512Sum-}" \
  || die "Failed to install the Maven distribution"

clean || :
exec_maven "$@"
