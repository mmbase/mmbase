#!/usr/bin/env bash
# Builds everything in one reactor.
#
#   ./build-all.sh            build, make the Central bundle, check it, then ask
#                             before uploading it as ONE deployment
#   ./build-all.sh install    (or any other goals) just runs those goals
#
# Central allows only a few publications a month, so a deploy:
#   1. builds everything and makes the bundle, without uploading (-DskipUpload)
#   2. checks the bundle with check-central-bundle.py
#   3. asks for confirmation (in BATCH_MODE: only if PUBLISH=true)
#   4. uploads, as a single deployment for all modules
# Components already on Central are left out (ignorePublishedComponents).
#
# PUBLISH_TO=github publishes to GitHub Packages instead (profile publish-github),
# with a plain 'deploy': no bundle and no publication limits. MAVEN_SETTINGS can
# name a settings.xml with the server 'github' (e.g. .github/settings.xml in CI).

# exit when any command fails
set -e
java -version
BATCH_MODE="${BATCH_MODE:-false}"
PROFILES="${PROFILES:-default}"
PUBLISH="${PUBLISH:-false}"
PUBLISH_TO="${PUBLISH_TO:-central}"

TARGET=deploy
if [ ! -z "$1" ] ; then
    TARGET=$@
fi

if [ -z "$PROFILES" ]; then
  echo "No PROFILES set, using default based on target=$TARGET"
  if [ "$TARGET" == "deploy" ] ; then
    PROFILE_ARG="deploy"
  else
    PROFILE_ARG="default"
  fi
else
  PROFILE_ARG="${PROFILES}"
fi

export MAVEN_ARGS="--no-transfer-progress --color always -P!development,default,${PROFILE_ARG} -Dpublish.to=${PUBLISH_TO}"
if [ -n "$MAVEN_SETTINGS" ] ; then
  export MAVEN_ARGS="$MAVEN_ARGS -s $MAVEN_SETTINGS"
fi
echo "MAVEN_ARGS=${MAVEN_ARGS}"

if [ $BATCH_MODE = 'true' ] ; then
  echo batch mode
  export MAVEN_ARGS="$MAVEN_ARGS -B"
else
  echo interactive mode
fi

DIR="$( cd -- "$( dirname -- "${BASH_SOURCE[0]}" )" &> /dev/null && pwd )"
MVN="$DIR/mvnw"
cd "$DIR"

if [ "$TARGET" != "deploy" ] ; then
  echo "============= Running clean $TARGET in $DIR"
  $MVN -U clean $TARGET
  exit
fi

VERSION=$($MVN -N -q help:evaluate -Dexpression=project.version -DforceStdout)
echo "Version: $VERSION"
if [ "$PUBLISH_TO" == "github" ] ; then
  echo "============= Deploying $VERSION to GitHub Packages"
  $MVN -U clean deploy
  exit
fi
if [[ "$VERSION" == *-SNAPSHOT ]] ; then
  # Snapshots go straight to the snapshot repository: no bundle, and they
  # don't count as publications.
  echo "============= Deploying snapshots"
  $MVN -U clean deploy
  exit
fi

echo "============= 1. Building and bundling, NOT uploading"
$MVN -U clean deploy -DskipUpload=true

BUNDLES=$(find "$DIR" -path '*/target/central-publishing/central-bundle.zip' -not -path '*/node_modules/*')
if [ -z "$BUNDLES" ] ; then
  echo "No central-bundle.zip found; nothing to publish?"
  exit 1
fi
COUNT=$(echo "$BUNDLES" | wc -l | tr -d ' ')
echo "Bundles:"
echo "$BUNDLES"
if [ "$COUNT" != "1" ] ; then
  echo "Expected exactly one bundle, found $COUNT: that would be $COUNT publications. Not uploading."
  exit 1
fi

echo "============= 2. Checking the bundle"
python3 -I "$DIR/check-central-bundle.py" $BUNDLES

echo "============= 3. Confirm"
if [ $BATCH_MODE = 'true' ] ; then
  if [ "$PUBLISH" != 'true' ] ; then
    echo "Batch mode and PUBLISH is not 'true': stopping before the upload."
    exit 0
  fi
else
  read -r -p "Upload this bundle to Central? This uses one of the monthly publications. [y/N] " answer
  if [ "$answer" != "y" ] && [ "$answer" != "Y" ] ; then
    echo "Not uploading."
    exit 0
  fi
fi

echo "============= 4. Uploading (one deployment)"
# no 'clean': reuse the build, but the plugin needs the deploy phase to upload
$MVN deploy -DskipTests
