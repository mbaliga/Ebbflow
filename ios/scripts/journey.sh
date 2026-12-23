#!/bin/bash
# Runs the tests and the walk through every screen in a simulator, and leaves the pictures in ios/pictures/.
set -uo pipefail
cd "$(dirname "$0")/.."
PHONE="${PHONE:-iPhone 17}"
rm -rf pictures; mkdir -p pictures
# Only the simulator writes made-up readings into Health; the app that ships has no such line.
/usr/libexec/PlistBuddy -c "Add :NSHealthUpdateUsageDescription string Made-up readings for the test" App/Info.plist 2>/dev/null
xcodebuild test -IDEBuildingContinueBuildingAfterErrors=YES -project Ebbflow.xcodeproj -scheme Ebbflow -configuration Debug -destination "platform=iOS Simulator,name=$PHONE" \
  -derivedDataPath DerivedData -resultBundlePath pictures/result.xcresult CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO -quiet > pictures/build.txt 2>&1
code=$?
grep -E "error:|failed|XCTAssert|Testing failed" pictures/build.txt | sort -u | head -80 | tee pictures/problems.txt
if [ -d pictures/result.xcresult ]; then
  xcrun xcresulttool export attachments --path pictures/result.xcresult --output-path pictures/raw >/dev/null 2>&1
  python3 - <<'P'
import json,os,re,shutil
raw='pictures/raw'; out='pictures/screens'; os.makedirs(out,exist_ok=True)
m=os.path.join(raw,'manifest.json')
if os.path.exists(m):
    for t in json.load(open(m)):
        test=re.sub(r'.*/|\(\)','',t.get('testIdentifier',''))
        for a in t.get('attachments',[]):
            f=os.path.join(raw,a['exportedFileName']); n=re.sub(r'_\d+_[0-9A-F-]{36}','',a.get('suggestedHumanReadableName','x'))
            if f.endswith(('.png','.txt')): shutil.copy(f,os.path.join(out,f'{test}-{n}'))
P
  for f in pictures/screens/*.png; do sips -Z 1300 "$f" >/dev/null 2>&1; done
  xcrun xcresulttool get test-results summary --path pictures/result.xcresult > pictures/summary.json 2>/dev/null
fi
rm -rf pictures/raw pictures/result.xcresult
tail -c 200000 pictures/build.txt > pictures/b && mv pictures/b pictures/build.txt
exit $code
