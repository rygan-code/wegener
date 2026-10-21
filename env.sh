#!/usr/bin/env bash
# Wegener build environment helper.
# Source this file to make sure JDK 21 is used for NeoForge 1.21.x development.
# Usage:  source ./env.sh   (then run ./gradlew build)

# Prefer a dedicated JDK 21 install if present; otherwise fall back to PATH java.
for candidate in "$HOME/.jdks"/jdk-21* "/c/Program Files/Eclipse Adoptium"/jdk-21* "/c/Program Files/Java"/jdk-21*; do
  if [ -x "$candidate/bin/java" ]; then
    export JAVA_HOME="$candidate"
    export PATH="$JAVA_HOME/bin:$PATH"
    break
  fi
done

echo "JAVA_HOME=${JAVA_HOME:-<unset, using PATH java>}"
java -version 2>&1 | head -1
