#!/usr/bin/env bash
# Independent N gate: no retry-until-pass, preserve all eight executions.
set -uo pipefail
cd "$(dirname "$0")/../.."
out=n-r2-loopback-results
mkdir -p "$out"
printf 'source_sha=%s\n' "$(git rev-parse HEAD)" > "$out/summary.txt"
failed=0
for round in $(seq 1 8); do
  dest="$out/round-$round"
  mkdir -p "$dest"
  # Remove only old test result XML so a configuration failure cannot be
  # misreported as a successful rerun. Never remove/skip actual test cases.
  rm -rf wireless-bridge/build/test-results/testDebugUnitTest
  if [[ -x ./gradlew ]]; then runner=./gradlew; else runner=gradle; fi
  "$runner" --daemon --max-workers=2 :wireless-bridge:testDebugUnitTest --rerun \
    --tests '*SocksRelayTest' --tests '*SocksUdpTest' \
    --tests '*RelayOptimizationTest' --tests '*RelayCapacityRegressionTest' --tests '*RelayBurstRegressionTest' \
    2>&1 | tee "$dest/gradle.log"
  code=${PIPESTATUS[0]}
  if [[ -d wireless-bridge/build/test-results/testDebugUnitTest ]]; then
    cp -r wireless-bridge/build/test-results/testDebugUnitTest "$dest/xml"
  fi
  if [[ "$code" != 0 ]]; then failed=1; fi
  printf 'round=%s exit=%s\n' "$round" "$code" | tee -a "$out/summary.txt"
done
# A pass also requires expected nonempty test reports in every repetition.
python3 - "$out" <<'PY'
import pathlib,sys,xml.etree.ElementTree as E
p=pathlib.Path(sys.argv[1])
names={'SocksRelayTest':3,'SocksUdpTest':2,'RelayOptimizationTest':2,'RelayCapacityRegressionTest':3,'RelayBurstRegressionTest':3}
bad=False
with (p/'summary.txt').open('a') as f:
    for i in range(1,9):
        suites={x.attrib['name'].rsplit('.',1)[-1]:x.attrib for x in
                (E.parse(q).getroot() for q in (p/f'round-{i}'/'xml').glob('TEST-*.xml'))}
        good=all(n in suites and int(suites[n]['tests'])==count and
                 not any(int(suites[n].get(k,'0')) for k in ('failures','errors','skipped'))
                 for n,count in names.items())
        print(f'round={i} xml={"PASS" if good else "FAIL"}',file=f)
        bad |= not good
sys.exit(int(bad))
PY
xml_code=$?
cat "$out/summary.txt"
if [[ "$failed" != 0 || "$xml_code" != 0 ]]; then exit 1; fi
