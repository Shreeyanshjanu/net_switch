param([string]$Serial)
$ErrorActionPreference = 'Stop'
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
if (!(Test-Path $adb)) { $adb = (Get-Command adb).Source }
$device = if ($Serial) { @('-s', $Serial) } else { @('-d') }
$package = 'com.example.net_switch'
$path = & $adb @device shell pm path --user 0 $package | Select-Object -First 1
if ($LASTEXITCODE -ne 0 -or $path -notmatch '^package:(/data/app/[a-zA-Z0-9_.~=/+-]+/base\.apk)$') {
    throw 'Connect one authorized phone and install Net Switch first.'
}
$apk = $Matches[1]
$name = 'net_switch_usb'
$log = '/data/local/tmp/net_switch_usb.log'
$entry = "$package.priv.NetworkHelper"
# An APK update can leave the old helper waiting on the same loopback port.
$processes = & $adb @device shell ps -A -o USER,PID,NAME
foreach ($line in $processes) {
    if ($line -match '^shell\s+(\d+)\s+net_switch_usb\s*$') {
        $oldHelper = $Matches[1]
        & $adb @device shell kill $oldHelper
        if ($LASTEXITCODE -ne 0) { throw 'Unable to stop the previous Net Switch helper.' }
        Start-Sleep -Seconds 1
    }
}
& $adb @device shell "CLASSPATH=$apk nohup app_process /system/bin --nice-name=$name $entry </dev/null >$log 2>&1 &"
Start-Sleep -Seconds 3
$helperPid = & $adb @device shell pidof $name
if (!$helperPid) {
    & $adb @device shell cat $log
    throw 'Helper failed to start.'
}
& $adb @device shell am start -n "$package/.MainActivity"
Write-Host "Helper running (PID $helperPid). Tap Refresh to check the current mode."
