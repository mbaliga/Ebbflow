#!/bin/bash
# Runs the tests and the walk through every screen in a simulator, and leaves the pictures in ios/pictures/.
# The app is made for an iPhone. An iPad runs it too, so the two longest walks are done there as well.
set -uo pipefail
cd "$(dirname "$0")/.."
PHONE="${PHONE:-iPhone 17}"
PAD="${PAD:-$(xcrun simctl list devices available | sed -nE 's/^ +(iPad[^(]*(\([^)]*\))?[^(]*) \([0-9A-F-]{36}\).*/\1/p' | head -1)}"
rm -rf pictures; mkdir -p pictures/screens
# Only the simulator writes made-up readings into Health; the app that ships has no such line.
/usr/libexec/PlistBuddy -c "Add :NSHealthUpdateUsageDescription string Made-up readings for the test" App/Info.plist 2>/dev/null

# walk <name> <device> [more for xcodebuild]
walk() {
  local name="$1" device="$2"; shift 2
  local result="pictures/$name.xcresult" raw="pictures/$name-raw"
  xcodebuild test -IDEBuildingContinueBuildingAfterErrors=YES -project Ebbflow.xcodeproj -scheme Ebbflow -configuration Debug -destination "platform=iOS Simulator,name=$device" \
    -derivedDataPath DerivedData -resultBundlePath "$result" CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO -quiet "$@" > "pictures/$name.txt" 2>&1
  local code=$?
  echo "$name: $device, $code" | tee -a pictures/problems.txt
  grep -E "error:|failed|XCTAssert|Testing failed" "pictures/$name.txt" | sort -u | head -80 | tee -a pictures/problems.txt
  if [ -d "$result" ]; then
    xcrun xcresulttool export attachments --path "$result" --output-path "$raw" >/dev/null 2>&1
    python3 - "$raw" "$name" <<'P'
import json,os,re,shutil,sys
raw,name=sys.argv[1:]; out='pictures/screens'; pre='' if name=='phone' else name+'-'
m=os.path.join(raw,'manifest.json')
if os.path.exists(m):
    for t in json.load(open(m)):
        test=re.sub(r'.*/|\(\)','',t.get('testIdentifier',''))
        for a in t.get('attachments',[]):
            f=os.path.join(raw,a['exportedFileName']); n=re.sub(r'_\d+_[0-9A-F-]{36}','',a.get('suggestedHumanReadableName','x'))
            if f.endswith(('.png','.txt')): shutil.copy(f,os.path.join(out,f'{pre}{test}-{n}'))
P
    xcrun xcresulttool get test-results summary --path "$result" > "pictures/summary$([ "$name" = phone ] || echo "-$name").json" 2>/dev/null
  fi
  rm -rf "$raw" "$result"
  tail -c 200000 "pictures/$name.txt" > pictures/b && mv pictures/b "pictures/$name.txt"
  return $code
}

walk phone "$PHONE"; code=$?
# Without a build there is nothing to walk through on an iPad.
if [ -n "$PAD" ] && ls pictures/screens/*.png >/dev/null 2>&1; then
  walk pad "$PAD" -only-testing:EbbflowJourney/JourneyTests/testSample -only-testing:EbbflowJourney/JourneyTests/testHealth || code=1
fi
for f in pictures/screens/*.png; do sips -Z 1300 "$f" >/dev/null 2>&1; done
exit $code
