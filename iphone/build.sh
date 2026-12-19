set -euo pipefail
export IPHONEOS_DEPLOYMENT_TARGET=26.0
target=aarch64-apple-ios
sdk=iphoneos
if [[ ${1:-} == simulator ]]; then
  target+=-sim
  sdk=iphonesimulator
  export CARGO_PROFILE_RELEASE_OPT_LEVEL=0
fi
cargo build --locked --manifest-path RustBridge/Cargo.toml --release --target "$target"
xcodegen generate
xcodebuild -project Unison.xcodeproj -scheme Unison -configuration Release -sdk "$sdk" ARCHS=arm64 ONLY_ACTIVE_ARCH=NO CODE_SIGNING_ALLOWED=NO CONFIGURATION_BUILD_DIR="$PWD/Build/Payload" build
cd Build
test -x Payload/Unison.app/Unison
if [[ $sdk == iphoneos ]]; then
  cp ../../pc/src-tauri/icons/128x128.png Payload/Unison.app/Icon.png
  zip -qr Unison.ipa Payload/Unison.app
else
  device=$(xcrun simctl list devices available -j | python3 -c 'import json,sys; print(next(d["udid"] for k,v in json.load(sys.stdin)["devices"].items() if "iOS-26" in k for d in v if "iPhone" in d["name"]))')
  xcrun simctl bootstatus "$device" -b
  xcrun simctl install "$device" Payload/Unison.app
  xcrun simctl launch "$device" fr.lulu.unison
  sleep 10
  xcrun simctl io "$device" screenshot Accueil.png
  for screen in Mini Lecteur Stories Blend Equipes; do
    args=(-layout-test)
    if [[ $screen == Lecteur ]]; then args+=(-player); fi
    if [[ $screen == Stories ]]; then args+=(-stories); fi
    if [[ $screen == Blend ]]; then args+=(-blend); fi
    if [[ $screen == Equipes ]]; then args+=(-teams); fi
    xcrun simctl launch --terminate-running-process "$device" fr.lulu.unison "${args[@]}"
    sleep 4
    xcrun simctl io "$device" screenshot "$screen.png"
    if [[ $screen == Mini ]]; then
      link=$(python3 - <<'PYTEST'
import base64, json, zlib
card = dict(n="Lou", p="2026-11", m=1820, c=603, r=42, a=["Solstice", "Rivage"], t=["Lumière"], u=["Solstice"], h=20, d=3, s=10, e="Balanced")
compressor = zlib.compressobj(wbits=-15)
packed = compressor.compress(json.dumps(card).encode()) + compressor.flush()
print("unison://wrapped?d=" + base64.urlsafe_b64encode(packed).decode().rstrip("="))
PYTEST
)
      xcrun simctl launch --terminate-running-process "$device" fr.lulu.unison -layout-test -quiz-link "$link"
      sleep 5
      xcrun simctl io "$device" screenshot Quiz.png
    fi
  done
fi
