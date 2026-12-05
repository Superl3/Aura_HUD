# N synthetic VPN verification (not shipped)
Build with JDK17, SDK36/build-tools36.0.0, existing debug signing key:
`python tools/n-network-probe/build.py <outside-repository-output-dir>`.
Install the probe only for an authorized physical trial, launch
`io.github.superl3.aurahud.nprobe/.ProbeActivity`, inspect
`adb logcat -d -s AuraNProbe:I`. Remove after the trial.
Separate ordinary app UID, no personal data, no provider APIs. The probe
refuses to issue requests unless its active network is a VPN. It selects that
network explicitly for a fixed example.com UDP DNS query to 1.1.1.1,
system resolver, HTTPS 204 and public IP HTTPS; reports only result codes.
A shell UID curl test is not equivalent to application VPN forwarding.
