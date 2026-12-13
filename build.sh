#!/usr/bin/env bash
set -euo pipefail

project_dir=$(cd "$(dirname "$0")" && pwd)
workspace_dir=$(dirname "$project_dir")
output_dir=${REVENANT_OUTPUT_DIR:-"$workspace_dir/outputs"}
minecraft_jar=${REVENANT_MINECRAFT_JAR:-"$HOME/Library/Application Support/ModrinthApp/meta/versions/26.2/26.2.jar"}
client_cp_file=${REVENANT_CLIENT_CP_FILE:-""}
if [[ -z "$client_cp_file" ]]; then
    if [[ -f "$workspace_dir/client.cp" ]]; then
        client_cp_file="$workspace_dir/client.cp"
    elif [[ -f "$workspace_dir/work/client.cp" ]]; then
        client_cp_file="$workspace_dir/work/client.cp"
    else
        client_cp_file="$workspace_dir/client.cp"
    fi
fi

fabric_modules=${REVENANT_FABRIC_MODULES:-""}
if [[ -z "$fabric_modules" ]]; then
    if [[ -d "$project_dir/build/audit/deps/fabric" ]]; then
        fabric_modules="$project_dir/build/audit/deps/fabric"
    elif [[ -d "$workspace_dir/autoVoidgloom/build/audit/deps/fabric" ]]; then
        fabric_modules="$workspace_dir/autoVoidgloom/build/audit/deps/fabric"
    elif [[ -d "$workspace_dir/fabric" ]]; then
        fabric_modules="$workspace_dir/fabric"
    else
        fabric_modules="$project_dir/build/audit/deps/fabric"
    fi
fi

baritone_jar=${REVENANT_BARITONE_JAR:-""}
if [[ -z "$baritone_jar" ]]; then
    if [[ -f "$project_dir/build/audit/deps/baritone-unoptimized-fabric-1.19.0.jar" ]]; then
        baritone_jar="$project_dir/build/audit/deps/baritone-unoptimized-fabric-1.19.0.jar"
    elif [[ -f "$workspace_dir/autoVoidgloom/build/audit/deps/baritone-unoptimized-fabric-1.19.0.jar" ]]; then
        baritone_jar="$workspace_dir/autoVoidgloom/build/audit/deps/baritone-unoptimized-fabric-1.19.0.jar"
    else
        baritone_jar="$project_dir/build/audit/deps/baritone-unoptimized-fabric-1.19.0.jar"
    fi
fi

dandelion_jar=${REVENANT_DANDELION_JAR:-""}
if [[ -z "$dandelion_jar" ]]; then
    if [[ -f "$project_dir/build/audit/deps/dandelion-1.0.0-alpha.22+26.2.jar" ]]; then
        dandelion_jar="$project_dir/build/audit/deps/dandelion-1.0.0-alpha.22+26.2.jar"
    elif [[ -f "$workspace_dir/autoVoidgloom/build/audit/deps/dandelion-1.0.0-alpha.22+26.2.jar" ]]; then
        dandelion_jar="$workspace_dir/autoVoidgloom/build/audit/deps/dandelion-1.0.0-alpha.22+26.2.jar"
    else
        dandelion_jar="$project_dir/build/audit/deps/dandelion-1.0.0-alpha.22+26.2.jar"
    fi
fi

if [[ ! -f "$minecraft_jar" || ! -s "$client_cp_file" || ! -d "$fabric_modules" ]]; then
    echo 'Set REVENANT_MINECRAFT_JAR, REVENANT_CLIENT_CP_FILE and REVENANT_FABRIC_MODULES to the local 26.2 dependencies.' >&2
    exit 1
fi
if [[ ! -f "$baritone_jar" ]]; then
    echo 'Set REVENANT_BARITONE_JAR to baritone-unoptimized-fabric-1.19.0.jar.' >&2
    exit 1
fi
if [[ ! -f "$dandelion_jar" ]]; then
    echo 'Set REVENANT_DANDELION_JAR to dandelion-1.0.0-alpha.22+26.2.jar.' >&2
    exit 1
fi

dependencies="$minecraft_jar:$(cat "$client_cp_file"):$baritone_jar:$dandelion_jar"
for module_name in fabric-api-base fabric-lifecycle-events-v1 fabric-key-mapping-api-v1 fabric-message-api-v1 fabric-rendering-v1; do
    set -- "$fabric_modules/$module_name"-*.jar
    if [[ $# -ne 1 || ! -f "$1" ]]; then
        echo "Expected exactly one $module_name JAR in $fabric_modules" >&2
        exit 1
    fi
    dependencies="$dependencies:$1"
done

mkdir -p "$project_dir/build" "$output_dir"
build_dir=$(mktemp -d "$project_dir/build/package.XXXXXX")
trap 'rm -rf "$build_dir"' EXIT
mkdir -p "$build_dir/classes" "$build_dir/tests"

find "$project_dir/src/main/java" -name '*.java' -print0 | xargs -0 javac --release 25 -Xlint:all,-classfile -Werror \
    -classpath "$dependencies" -d "$build_dir/classes"
find "$project_dir/src/test/java" -name '*.java' -print0 | xargs -0 javac --release 25 -Xlint:all,-classfile -Werror \
    -classpath "$build_dir/classes:$dependencies" -d "$build_dir/tests"

java -cp "$build_dir/tests:$build_dir/classes:$dependencies" local.revenant.core.RevenantObserverChecks
java -cp "$build_dir/tests:$build_dir/classes:$dependencies" local.revenant.combat.RevenantBackendChecks
java -cp "$build_dir/tests:$build_dir/classes:$dependencies" local.revenant.fabric.RevenantHudChecks
java -cp "$build_dir/tests:$build_dir/classes:$dependencies" local.revenant.fabric.RevenantConfigAndVisualsChecks
(
    cd "$build_dir"
    unzip -p "$baritone_jar" META-INF/jars/nether-pathfinder-1.6.jar > nether-pathfinder.jar
    java --sun-misc-unsafe-memory-access=allow --enable-native-access=ALL-UNNAMED \
        -cp "$build_dir/tests:$build_dir/classes:$build_dir/nether-pathfinder.jar:$dependencies" \
        local.revenant.fabric.RevenantFabricAdapterChecks
)

cp -R "$project_dir/src/main/resources/." "$build_dir/classes/"

artifact=autoRevenant-1.0.5+26.2.jar
jar --create --file "$build_dir/$artifact" --date=2026-12-02T00:00:00Z -C "$build_dir/classes" .
java -cp "$build_dir/tests:$build_dir/$artifact:$dependencies" \
    local.revenant.fabric.RevenantLaunchCompatibilityChecks "$build_dir/$artifact"
cp "$build_dir/$artifact" "$output_dir/$artifact"
printf '%s\n' "$output_dir/$artifact"
