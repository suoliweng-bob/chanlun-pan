#!/usr/bin/env bash
set -u
cd "$(dirname "$0")/.." || exit 1
JDK=/home/user/android/jdk-17.0.9+9
rm -rf core/out/*
SRCS=$(find core/src core/stub core/aux -name '*.java')
SRCS="$SRCS $(find core -maxdepth 1 -name '*.java' \
  ! -name 'CandTest.java' ! -name 'GoldenTest.java' ! -name 'PickTest.java')"
"$JDK/bin/javac" -encoding UTF-8 -nowarn -cp core/json.jar -d core/out $SRCS
echo "EXIT=$?"
echo "class count: $(find core/out -name '*.class' | wc -l)"
