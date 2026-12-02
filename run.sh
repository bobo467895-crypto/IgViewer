#!/bin/bash
set -e
cd "$(dirname "$0")"
if [ -x ./gradlew ]; then G=./gradlew; else G=gradle; fi
$G assembleDebug
