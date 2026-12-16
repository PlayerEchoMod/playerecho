#!/bin/bash
# 把构建好的 jar 装进 HMCL 实例。Minecraft 正在运行时拒绝覆盖：
# 游戏按需从 jar 读类，运行中覆盖会让之后第一次用到的类读出错位数据而崩溃（2026-10-24 17:48 实例崩溃即此原因）。
# 0.8.0 起 jar 名 playerecho-<版本>.jar；复制前删掉改名前的 fake-soldiers-*.jar 和其他版本的 playerecho-*.jar（AC-NAME-9）。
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
for inst in "${@:-1.21.11-Fabric 1.21.11-Fabric-Alt}"; do
  for i in $inst; do
    # 换版本 / 改名时先删旧 jar，避免同一个 mod 两份同时加载
    find "$VERSIONS/$i/mods" -maxdepth 1 \( -name 'fake-soldiers-*.jar' -o \( -name 'playerecho-*.jar' ! -name "$NAME" \) \) -print -delete
    cp "$JAR" "$VERSIONS/$i/mods/" && echo "installed $VER -> $i"
  done
done
