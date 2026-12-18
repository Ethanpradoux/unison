set -euo pipefail
export IPHONEOS_DEPLOYMENT_TARGET=26.0
target=aarch64-apple-ios
sdk=iphoneos
if [[ ${1:-} == simulator ]]; then
  target+=-sim
  sdk=iphonesimulator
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
fi
