#!/usr/bin/env bash
# A test-only agent exercises the real reobfuscated JAR; no gameplay commands.
set -euo pipefail
if [[ $# != 4 ]]; then
  echo "usage: $0 BASELINE_SERVER NEW_SERVER_DIRECTORY GAMEPLAY_JAR BUILD_LIBS" >&2
  exit 2
fi
baseline=$(realpath "$1")
target=$(realpath -m "$2")
gameplay=$(realpath "$3")
libs=$(realpath "$4")
if [[ -e "$target" ]]; then
  echo "Refusing existing directory: $target (use a new disposable directory)" >&2
  exit 2
fi
agent=("$libs"/*-runtime-validation-agent.jar)
helper=("$libs"/*-runtime-validation.jar)
# The test artifacts live in their own folder, apart from the gameplay JAR.
if [[ ! -f ${agent[0]:-} || ! -f ${helper[0]:-} ]]; then
  agent=("$libs"/validation/*-runtime-validation-agent.jar)
  helper=("$libs"/validation/*-runtime-validation.jar)
fi
[[ ${#agent[@]} == 1 && -f ${agent[0]} && ${#helper[@]} == 1 && -f ${helper[0]} ]]
probe=${NPC_RUNTIME_PROBE:-standard}
case "$probe" in
  standard) probe_class=ru.projectkingdom.validation.RuntimeProbe; phases=2; timeout_seconds=480 ;;
  forestry) probe_class=ru.projectkingdom.validation.ForestryRuntimeProbe; phases=2; timeout_seconds=480 ;;
  individual) probe_class=ru.projectkingdom.validation.McaIndividualLifeProbe; phases=1; timeout_seconds=480 ;;
  autonomous) probe_class=ru.projectkingdom.validation.AutonomousMineProbe; phases=1; timeout_seconds=900 ;;
  *) echo "Unknown NPC_RUNTIME_PROBE: $probe" >&2; exit 2 ;;
esac
rock=${NPC_RUNTIME_ROCK:-false}
rock_block=${NPC_RUNTIME_ROCK_BLOCK:-tfc:rock/raw/granite}
gravel_block=${NPC_RUNTIME_GRAVEL_BLOCK:-tfc:rock/gravel/basalt}
if [[ "$probe" == autonomous && "$rock" == true ]]; then phases=2; fi
# The argument file of Forge carries the class path separator of the platform.
forge_dir="libraries/net/minecraftforge/forge/${NPC_RUNTIME_FORGE:-1.20.1-47.4.10}"
forge_args="$forge_dir/unix_args.txt"
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) forge_args="$forge_dir/win_args.txt" ;;
esac
mkdir -p "$target/mods" "$target/npc-runtime-world"
# A Windows junction exposes the libraries of the baseline without copying them.
link_dir() {
  local src="$1" dst="$2"
  case "$(uname -s)" in
    MINGW*|MSYS*|CYGWIN*)
      local src_win dst_win
      src_win="$(cygpath -w "$src")"
      dst_win="$(cygpath -w "$dst")"
      if MSYS_NO_PATHCONV=1 powershell.exe -NoProfile -ExecutionPolicy Bypass \
          -Command "New-Item -ItemType Junction -Path '$dst_win' -Target '$src_win' | Out-Null" \
          >/dev/null 2>&1; then
        return 0
      fi
      ;;
  esac
  cp -R "$src" "$dst"
}
link_dir "$baseline/libraries" "$target/libraries"
cp "$baseline/eula.txt" "$target/eula.txt"
# The game jar of the server lives in the versions of the baseline.
[[ ! -d "$baseline/versions" ]] || link_dir "$baseline/versions" "$target/versions"
# Copy only the installed dependency jars, replacing every older Kingdom JAR.
for dependency in "$baseline"/mods/*.jar; do
  case "$(basename "$dependency")" in kingdomnpc-*.jar) continue ;; esac
  cp "$dependency" "$target/mods/"
done
cp "$gameplay" "$target/mods/"
[[ ! -d "$baseline/config" ]] || cp -R "$baseline/config" "$target/config"
[[ ! -d "$baseline/defaultconfigs" ]] || cp -R "$baseline/defaultconfigs" "$target/defaultconfigs"
cat > "$target/server.properties" <<'PROPERTIES'
level-name=npc-runtime-world
level-seed=830424
level-type=minecraft:flat
generator-settings={"layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}],"biome":"minecraft:plains"}
generate-structures=false
spawn-protection=0
online-mode=false
server-ip=127.0.0.1
server-port=0
view-distance=2
simulation-distance=2
max-tick-time=120000
PROPERTIES
echo disposable-npc-runtime-validation-v1 > "$target/npc-runtime-world/.npc-runtime-validation-world"
cd "$target"
# The JVM understands the paths of the platform, not the ones of the shell.
java_path() {
  case "$(uname -s)" in
    MINGW*|MSYS*|CYGWIN*) cygpath -w "$1" ;;
    *) printf '%s' "$1" ;;
  esac
}
for ((phase=1; phase<=phases; phase++)); do
  timeout --signal=TERM --kill-after=20s "${timeout_seconds}s" java -XX:ActiveProcessorCount=2 -Xms512m -Xmx2G \
    -Dnpc.runtime.enabled=true \
    "-Dnpc.runtime.rock=$rock" \
    "-Dnpc.runtime.rockBlock=$rock_block" \
    "-Dnpc.runtime.gravelBlock=$gravel_block" \
    "-Dnpc.runtime.probeClass=$probe_class" \
    "-Dnpc.runtime.allowedWorld=$(java_path "$target/npc-runtime-world")" \
    "-javaagent:$(java_path "${agent[0]}")=$(java_path "${helper[0]}")" \
    @${forge_args} nogui \
    > "npc-runtime-phase-$phase.log" 2>&1
  if rg -q '\[NPC-(RUNTIME|AUTONOMOUS|FORESTRY)\] FAIL' "npc-runtime-phase-$phase.log"; then
    cat "npc-runtime-phase-$phase.log" >&2
    exit 1
  fi
  [[ "$probe" != standard || -f npc-runtime-world/npc-runtime-checkpoint.properties ]]
  if [[ "$probe" == autonomous && "$rock" == true && "$phase" == 1 ]]; then
    [[ -f npc-runtime-world/npc-autonomous-checkpoint.properties ]]
    [[ ! -f npc-runtime-world/npc-autonomous-PASS ]]
  fi
done
if [[ "$probe" == forestry ]]; then
  [[ -f npc-runtime-world/npc-forestry-PASS ]]
elif [[ "$probe" == individual ]]; then
  [[ -f npc-runtime-world/npc-individual-life-PASS ]]
elif [[ "$probe" == autonomous ]]; then
  [[ -f npc-runtime-world/npc-autonomous-PASS ]]
else
  [[ -f npc-runtime-world/npc-runtime-PASS ]]
fi
rg '\[NPC-(RUNTIME|AUTONOMOUS|FORESTRY)\]' npc-runtime-phase-*.log
