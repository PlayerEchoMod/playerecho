#!/bin/bash
# 把构建好的 jar 装进 HMCL 实例。Minecraft 正在运行时拒绝覆盖：
# 游戏按需从 jar 读类，运行中覆盖会让之后第一次用到的类读出错位数据而崩溃（2026-10-24 17:48 实例崩溃即此原因）。
# 默认只装主实例。显式指定时每个实例名占一个参数，见 C29。
# PE_VERSIONS 可指向别的 versions 目录（脚本自测用），默认是本机 HMCL；PE_VERSION 可覆写版本号。
set -e
ROOT="$(dirname "$0")/.."
VER=${PE_VERSION:-$(sed -n 's/^mod_version=//p' "$ROOT/gradle.properties" | tr -d '\r')}
NAME=playerecho-$VER.jar
JAR="$ROOT/build/libs/$NAME"
[ -f "$JAR" ] || { echo "找不到 $JAR，先 ./gradlew :fabric:build"; exit 1; }
VERSIONS=${PE_VERSIONS:-$HOME/Desktop/HMCL/.minecraft/versions}
running=$(powershell -NoProfile -Command "@(Get-CimInstance Win32_Process -Filter \"name like 'java%'\" | Where-Object { \$_.CommandLine -match 'KnotClient|net\.minecraft\.client' }).Count")
if [ "${running//[$'\r\n ']/}" != "0" ]; then
  echo "Minecraft 正在运行，没有安装。关掉游戏后重跑 tools/install.sh"
  exit 1
fi
if [ "$#" -eq 0 ]; then set -- 1.21.11-Fabric; fi
for inst in "$@"; do
  case "$inst" in ''|.|..|*/*|*\\*) echo "无效的实例名：$inst" >&2; exit 1;; esac
  mods="$VERSIONS/$inst/mods"
  [ -d "$mods" ] || { echo "找不到 $mods" >&2; exit 1; }
  # 录制插件也以 playerecho- 开头，只有主模组紧跟数字版本号。
  find "$mods" -maxdepth 1 -type f \( -name 'fake-soldiers-[0-9]*.jar' -o -name 'playerecho-[0-9]*.jar' \) ! -name "$NAME" -print -delete
  cp "$JAR" "$mods/"
  echo "installed $VER -> $inst"
done
