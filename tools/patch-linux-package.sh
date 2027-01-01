#!/usr/bin/env bash
# Adds AppStream metadata, themed icons, copyright/license and a proper desktop
# entry to the Linux packages produced by jpackage (deb and rpm).
#
# Usage:
#   APP_VERSION=1.1.4 tools/patch-linux-package.sh path/to/*.deb path/to/*.rpm
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"

PACKAGE_NAME="${PACKAGE_NAME:-pageport-devel}"
APP_ID="${APP_ID:-com.pageport.notes.devel}"
APP_NAME="${APP_NAME:-Pageport Devel}"
APP_VERSION="${APP_VERSION:?APP_VERSION is required}"
APP_SUMMARY="${APP_SUMMARY:-Plain-text Markdown notes in your own Google Drive}"
HOMEPAGE="${HOMEPAGE:-https://pageport.scszero.com}"
BUGTRACKER="${BUGTRACKER:-https://github.com/SergioZ3R0/pageport/issues}"
REPO_URL="${REPO_URL:-https://github.com/SergioZ3R0/pageport}"
MAINTAINER="${MAINTAINER:-SergioZ3R0 <104630377+SergioZ3R0@users.noreply.github.com>}"
LICENSE_FILE="${LICENSE_FILE:-$ROOT/LICENSE}"
ICON_512="${ICON_512:-$ROOT/desktopApp/icons/pageport.png}"
ICON_256="${ICON_256:-$ROOT/desktopApp/icons/pageport-256.png}"
ICON_128="${ICON_128:-$ROOT/desktopApp/icons/pageport-128.png}"
RELEASE_NOTES_FILE="${RELEASE_NOTES_FILE:-$ROOT/desktopApp/packaging/linux/release-notes.txt}"
RELEASE_DATE="${RELEASE_DATE:-$(date -u +%F)}"

if [ "$#" -eq 0 ]; then
  echo "usage: $0 <package.deb|package.rpm> [...]" >&2
  exit 2
fi

for required in "$LICENSE_FILE" "$ICON_512" "$ICON_256" "$ICON_128" "$RELEASE_NOTES_FILE"; do
  if [ ! -f "$required" ]; then
    echo "missing required file: $required" >&2
    exit 1
  fi
done

xml_escape() {
  printf '%s' "$1" | sed -e 's/&/\&amp;/g' -e 's/</\&lt;/g' -e 's/>/\&gt;/g'
}

write_appstream() {
  local root="$1" desktop_id="$2"
  local dir="$root/usr/share/metainfo"
  local file="$dir/$APP_ID.metainfo.xml"
  mkdir -p "$dir"
  {
    cat <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<component type="desktop-application">
  <id>${APP_ID}</id>
  <metadata_license>CC0-1.0</metadata_license>
  <project_license>Apache-2.0</project_license>
  <name>$(xml_escape "$APP_NAME")</name>
  <summary>$(xml_escape "$APP_SUMMARY")</summary>
  <description>
    <p>Pageport keeps every note as a real Markdown file with YAML front matter inside a Pageport folder of your own Google Drive.</p>
    <p>Switch phones, format your PC or stop using the app tomorrow: your notes stay readable plain text.</p>
    <p>Features include offline-first sync with conflict copies, a task board, separate profiles, a local folder mirror, one-time folder import, in-app updates and an MCP server for AI agents.</p>
  </description>
  <developer id="com.pageport">
    <name>SergioZ3R0</name>
  </developer>
  <url type="homepage">$(xml_escape "$HOMEPAGE")</url>
  <url type="bugtracker">$(xml_escape "$BUGTRACKER")</url>
  <url type="vcs-browser">$(xml_escape "$REPO_URL")</url>
  <icon type="stock">${APP_ID}</icon>
  <launchable type="desktop-id">$(xml_escape "$desktop_id")</launchable>
  <provides>
    <binary>$(xml_escape "$PACKAGE_NAME")</binary>
  </provides>
  <categories>
    <category>Office</category>
    <category>Utility</category>
  </categories>
  <releases>
    <release version="$(xml_escape "$APP_VERSION")" date="$(xml_escape "$RELEASE_DATE")">
      <description>
EOF
    while IFS= read -r line || [ -n "$line" ]; do
      line="${line%$'\r'}"
      if [ -z "${line// /}" ]; then
        continue
      fi
      printf '        <p>%s</p>\n' "$(xml_escape "$line")"
    done < "$RELEASE_NOTES_FILE"
    cat <<EOF
      </description>
    </release>
  </releases>
  <content_rating type="oars-1.1"/>
</component>
EOF
  } > "$file"
}

write_common_files() {
  local root="$1"
  install -Dm644 "$ICON_512" "$root/usr/share/icons/hicolor/512x512/apps/${APP_ID}.png"
  install -Dm644 "$ICON_256" "$root/usr/share/icons/hicolor/256x256/apps/${APP_ID}.png"
  install -Dm644 "$ICON_128" "$root/usr/share/icons/hicolor/128x128/apps/${APP_ID}.png"

  local docdir="$root/usr/share/doc/${PACKAGE_NAME}"
  install -d "$docdir"
  install -m644 "$LICENSE_FILE" "$docdir/LICENSE"
  cat > "$docdir/copyright" <<EOF
Format: https://www.debian.org/doc/packaging-manuals/copyright-format/1.0/
Upstream-Name: Pageport
Upstream-Contact: SergioZ3R0
Source: ${HOMEPAGE}

Files: *
Copyright: 2026 SergioZ3R0
License: Apache-2.0
 On Debian systems, the complete text of the Apache License 2.0 can be found in
 /usr/share/common-licenses/Apache-2.0. A copy is also installed next to this
 file as LICENSE.
EOF
}

# Patches the desktop entry inside the app image, renames it to <APP_ID>.desktop
# and prints its absolute path inside the installed app (e.g. /opt/.../APP_ID.desktop).
patch_desktop() {
  local root="$1"
  local old desktop_dir old_abs new_abs
  old="$(find "$root/opt" -type f -name '*.desktop' | sort | head -n 1)"
  if [ -z "$old" ]; then
    echo "no .desktop file found inside package" >&2
    exit 1
  fi
  desktop_dir="$(dirname "$old")"
  old_abs="/${old#"$root"/}"
  new_abs="${desktop_dir#"$root"}/${APP_ID}.desktop"

  local tmp="${old}.tmp"
  {
    grep -v -E '^(Name|Name\[|Comment|Comment\[|Icon|Categories|Keywords)=' "$old" || true
    echo "Name=${APP_NAME}"
    echo "Comment=${APP_SUMMARY}"
    echo "Icon=${APP_ID}"
    echo "Categories=Office;Utility;"
    echo "Keywords=notes;markdown;google;drive;tasks;"
  } > "$tmp"
  mv "$tmp" "$old"
  if [ "$old" != "$desktop_dir/${APP_ID}.desktop" ]; then
    mv "$old" "$desktop_dir/${APP_ID}.desktop"
  fi
  printf '%s\n%s\n' "$old_abs" "$new_abs"
}

patch_deb() {
  local pkg="$1"
  local tmp old_desktop new_desktop desktop_id root
  tmp="$(mktemp -d)"
  trap 'rm -rf "$tmp"' RETURN
  root="$tmp/root"
  dpkg-deb -R "$pkg" "$root"

  write_common_files "$root"
  {
    read -r old_desktop
    read -r new_desktop
  } < <(patch_desktop "$root")
  desktop_id="$(basename "$new_desktop")"
  write_appstream "$root" "$desktop_id"

  local script
  for script in "$root"/DEBIAN/*; do
    [ -f "$script" ] || continue
    if [ "$old_desktop" != "$new_desktop" ] && grep -qF "$old_desktop" "$script"; then
      sed -i "s|${old_desktop}|${new_desktop}|g" "$script"
    fi
    if grep -q '^xdg-desktop-menu install ' "$script"; then
      sed -i 's|^xdg-desktop-menu install |xdg-desktop-menu install --novendor |' "$script"
    fi
  done

  local control="$root/DEBIAN/control"
  sed -i "s|^Maintainer:.*|Maintainer: ${MAINTAINER}|" "$control"
  sed -i "s|^Section:.*|Section: office|" "$control"
  sed -i "s|^Description:.*|Description: ${APP_SUMMARY}|" "$control"
  awk -v h="Homepage: ${HOMEPAGE}" '
    /^Homepage:/ { next }
    /^$/ && !done { print h; done = 1 }
    { print }
    END { if (!done) print h }
  ' "$control" > "${control}.tmp"
  mv "${control}.tmp" "$control"

  dpkg-deb --root-owner-group -b "$root" "$pkg" >/dev/null
  echo "patched deb: $pkg"
}

patch_rpm() {
  local pkg="$1"
  local tmp old_desktop new_desktop desktop_id root spec topdir
  tmp="$(mktemp -d)"
  trap 'rm -rf "$tmp"' RETURN
  root="$tmp/root"
  mkdir -p "$root"
  rpm2cpio "$pkg" | (cd "$root" && cpio -idm --quiet)

  write_common_files "$root"
  {
    read -r old_desktop
    read -r new_desktop
  } < <(patch_desktop "$root")
  desktop_id="$(basename "$new_desktop")"
  write_appstream "$root" "$desktop_id"

  topdir="$tmp/rpmbuild"
  mkdir -p "$topdir"/{BUILD,RPMS,SOURCES,SPECS,SRPMS}
  spec="$tmp/${PACKAGE_NAME}.spec"
  local licenses_entry=""
  if [ -d "$root/usr/share/licenses" ]; then
    licenses_entry="/usr/share/licenses"
  fi
  cat > "$spec" <<EOF
Name: ${PACKAGE_NAME}
Version: ${APP_VERSION}
Release: 1
Summary: ${APP_SUMMARY}
License: Apache-2.0
URL: ${HOMEPAGE}
Vendor: SergioZ3R0
Group: Applications/Productivity
AutoReqProv: no
Requires: /bin/sh
Requires: xdg-utils
BuildArch: x86_64

%description
${APP_SUMMARY}

%install
cp -a "${root}/." %{buildroot}/

%files
/opt/${PACKAGE_NAME}
/usr/share/metainfo/${APP_ID}.metainfo.xml
/usr/share/icons/hicolor/128x128/apps/${APP_ID}.png
/usr/share/icons/hicolor/256x256/apps/${APP_ID}.png
/usr/share/icons/hicolor/512x512/apps/${APP_ID}.png
/usr/share/doc/${PACKAGE_NAME}
${licenses_entry}

%post
xdg-desktop-menu install --novendor ${new_desktop} || true

%preun
if [ "\$1" = 0 ]; then
  xdg-desktop-menu uninstall ${new_desktop} || true
fi
EOF

  rpmbuild --define "_topdir ${topdir}" -bb "$spec" >/dev/null
  local built="$topdir/RPMS/x86_64/${PACKAGE_NAME}-${APP_VERSION}-1.x86_64.rpm"
  if [ ! -f "$built" ]; then
    echo "rpmbuild did not produce expected file: $built" >&2
    exit 1
  fi
  cp "$built" "$pkg"
  echo "patched rpm: $pkg"
}

for pkg in "$@"; do
  case "$pkg" in
    *.deb) patch_deb "$pkg" ;;
    *.rpm) patch_rpm "$pkg" ;;
    *) echo "unsupported package type: $pkg" >&2; exit 1 ;;
  esac
done
