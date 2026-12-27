#!/usr/bin/env bash
set -euo pipefail

# 只格式化明确指定的文件，避免将其他开发者的未提交修改带入本次变更。
cd "$(git rev-parse --show-toplevel)"
if (( $# < 2 )) || [[ $1 != check && $1 != apply ]]; then
  echo '用法: bash scripts/format-changes.sh check|apply <仓库相对路径> ...' >&2
  exit 2
fi
mode=$1
shift
declare -A modules=()
java=()
web=()
for path in "$@"; do
  [[ -f $path && $path != /* && $path != *..* && $path != -* ]] || exit 2
  case "$path" in
    agentstart-*/src/*.java)
      module=${path%%/src/*}
      [[ -f $module/pom.xml && $path =~ ^[a-zA-Z0-9_./-]+$ ]] || exit 2
      modules["$module"]=1
      java+=(".*\\Q$path\\E")
      ;;
    frontend/*.vue|frontend/*.ts|frontend/*.tsx|frontend/*.js|frontend/*.mjs) web+=("$path") ;;
    *) echo "不支持的文件：$path" >&2; exit 2 ;;
  esac
done

if (( ${#java[@]} )); then
  IFS=,
  mvn -q -pl "${!modules[*]}" "-DspotlessFiles=${java[*]}" "spotless:$mode"
  unset IFS
fi
if (( ${#web[@]} )); then
  flag=--check
  if [[ $mode == apply ]]; then flag=--write; fi
  prettier=(npm exec --yes --package=prettier@3.9.10 -- prettier)
  if [[ -n ${PRETTIER_BIN:-} ]]; then prettier=("$PRETTIER_BIN"); fi
  "${prettier[@]}" --single-quote --tab-width 2 --print-width 100 --trailing-comma all "$flag" "${web[@]}"
fi
