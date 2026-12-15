param([string]$Serial, [switch]$Preview)
$ErrorActionPreference = 'Stop'

function Get-NetworkTileOrder([string]$Order, [string]$Package) {
    if (!$Order -or $Order -eq 'null' -or $Order -match "['\r\n]" -or $Order -match '(^,|,,|,$)') {
        throw 'Android did not return a usable Quick Settings layout. No changes made.'
    }
    $tiles = $Order.Split(',')
    $component = 'com.example.net_switch.qs.NetworkTileService'
    $names = @("custom($Package/$component)")
    if ($Package -eq 'com.example.net_switch') {
        $names += "custom($Package/.qs.NetworkTileService)"
    }
    $target = @($tiles | Where-Object { $names -ccontains $_ })
    if ($target.Count -ne 1) {
        throw 'Add the 4G / 5G tile first. This phone may use a different layout format.'
    }
    $rest = @($tiles | Where-Object { $_ -cne $target[0] })
    return ($target + $rest) -join ','
}

$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
if (!(Test-Path $adb)) { $adb = (Get-Command adb).Source }
$device = if ($Serial) { @('-s', $Serial) } else { @('-d') }
function Read-NetworkTileLayout {
    $value = & $adb @device shell settings --user current get secure sysui_qs_tiles
    if ($LASTEXITCODE -ne 0 -or @($value).Count -ne 1) {
        throw 'Connect one authorized Android phone with USB debugging enabled.'
    }
    return [string]$value
}

$package = if ($Preview) { 'com.shreeyanshjanu.networktile' } else { 'com.example.net_switch' }
$original = Read-NetworkTileLayout
$updated = Get-NetworkTileOrder $original $package
if ($updated -ceq $original) {
    Write-Host 'The tile is already first.'
    return
}
if ((Read-NetworkTileLayout) -cne $original) { throw 'Layout changed. Retry when finished editing tiles.' }
& $adb @device shell "settings --user current put secure sysui_qs_tiles '$updated'"
if ($LASTEXITCODE -ne 0) { throw 'Android rejected the layout change.' }
Start-Sleep -Seconds 1
$saved = Read-NetworkTileLayout
if ($saved -ceq $original) {
    # Some Android versions restore their internal order after an external write.
    # Use only a recognized, English SystemUI editor with the target in view.
    function Read-SystemControls {
        $dump = (& $adb @device exec-out uiautomator dump /dev/tty) -join ''
        if ($dump -notmatch '(?s)<hierarchy.*</hierarchy>') { throw 'Unlock the phone and retry.' }
        $tree = [xml]$Matches[0]
        $tree.SelectNodes('//node[@package="com.android.systemui"]')
    }
    function Get-TilePoint($node, $fraction = 0.47) {
        if ($node.bounds -notmatch '^\[(\d+),(\d+)\]\[(\d+),(\d+)\]$') { throw 'Tile bounds unavailable.' }
        $x = [int]$Matches[1] + [int](([int]$Matches[3] - [int]$Matches[1]) * $fraction)
        $y = [int](([int]$Matches[2] + [int]$Matches[4]) / 2)
        return @($x, $y)
    }
    $editing = $false
    try {
        & $adb @device shell cmd statusbar expand-settings
        Start-Sleep -Seconds 1
        $edit = @(Read-SystemControls | Where-Object { $_.'content-desc' -eq 'Edit order of Quick Settings.' })
        if ($edit.Count -ne 1) { throw 'This Quick Settings editor is unsupported. Use Edit to move the tile.' }
        $point = Get-TilePoint $edit[0]
        & $adb @device shell input tap $point[0] $point[1]
        Start-Sleep -Seconds 1
        $nodes = @(Read-SystemControls)
        if (!($nodes | Where-Object { $_.'resource-id' -eq 'com.android.systemui:id/customize_container' })) {
            throw 'Cannot confirm the Quick Settings editor.'
        }
        $editing = $true
        $labels = @($nodes | Where-Object { $_.'resource-id' -eq 'com.android.systemui:id/tile_label' })
        $index = [array]::IndexOf($original.Split(','), $updated.Split(',')[0])
        if ($index -lt 1 -or $index -ge $labels.Count) { throw 'Tile is outside the visible editor. Move it manually.' }
        $source = $labels[$index].ParentNode.ParentNode
        $first = $labels[0].ParentNode.ParentNode
        if ($source.text -notmatch '^(5G Auto|4G / LTE|4G Only|4G / 5G|2G / 3G), 4G\s*/\s*5G Switch( Quick Tile)?$' -or
            (Read-NetworkTileLayout) -cne $original) { throw 'Could not confirm tile identity and position.' }
        $from = Get-TilePoint $source
        $to = Get-TilePoint $first 0.16
        & $adb @device shell input touchscreen draganddrop $from[0] $from[1] $to[0] $to[1] 2800
        Start-Sleep -Seconds 1
    } finally {
        if ($editing) { & $adb @device shell input keyevent BACK }
        & $adb @device shell cmd statusbar collapse
    }
}
if ((Read-NetworkTileLayout) -cne $updated) { throw 'Could not verify the new order. Check Quick Settings.' }
Write-Host '4G / 5G is first in the saved tile list. Check the shade for any fixed manufacturer controls.'
