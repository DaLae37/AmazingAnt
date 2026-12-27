#!/bin/sh
set -eu

jdk=$1
archive=$2
icon=$3
dest=$4
identifier=$5

if [ "$(uname -s)" != Darwin ] || [ ! -x "$jdk/bin/jpackage" ]; then
	echo "macOS와 jpackage가 포함된 JDK가 필요합니다." >&2
	exit 1
fi

mkdir -p "$dest"
work=$(mktemp -d "$dest/.package.XXXXXX")
trap 'rm -rf "$work"' EXIT
mkdir "$work/input" "$work/AmazingAnt.iconset"
cp "$archive" "$work/input/"

# Finder와 Dock에서 같은 아이콘을 사용하도록 일반 화면과 Retina 크기별로 구성
for size in 16 32 128 256 512; do
	base="$work/AmazingAnt.iconset/icon_${size}x${size}"
	sips -z "$size" "$size" "$icon" --out "$base.png" >/dev/null
	double=$((size * 2))
	sips -z "$double" "$double" "$icon" --out "$base@2x.png" >/dev/null
done
iconutil -c icns "$work/AmazingAnt.iconset" -o "$work/AmazingAnt.icns"

# 기본 빌드용 JDK에서도 javac를 실행할 수 있도록 현재 JDK 사용
"$jdk/bin/jpackage" --type app-image --name AmazingAnt \
	--mac-package-identifier "$identifier" --icon "$work/AmazingAnt.icns" \
	--runtime-image "$jdk" --input "$work/input" --main-jar "$(basename "$archive")" --dest "$work"

app="$dest/AmazingAnt.app"
previous="$work.previous.app"
# 최초 빌드에서는 Gradle이 출력 디렉터리만 미리 생성함
if [ -e "$app" ] && ! rmdir "$app" 2>/dev/null; then
	[ "$(plutil -extract CFBundleIdentifier raw "$app/Contents/Info.plist")" = "$identifier" ] || exit 1
	mv "$app" "$previous"
fi
if mv "$work/AmazingAnt.app" "$app"; then
	if [ -d "$previous" ]; then
		mv "$previous" "$work/previous.app"
	fi
else
	if [ -d "$previous" ]; then
		mv "$previous" "$app"
	fi
	exit 1
fi
