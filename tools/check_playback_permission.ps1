param(
    [string]$Adb = 'C:\Android\platform-tools\adb.exe',
    [string]$Url = 'https://storage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4'
)

$ErrorActionPreference = 'Stop'
$package = 'com.xingchen.tv.leanback'
$component = "$package/com.fongmi.android.tv.ui.activity.HomeActivity"

function Invoke-Adb {
    $result = & $Adb @args 2>&1
    if ($LASTEXITCODE -ne 0) { throw ($result -join "`n") }
    return ($result -join "`n")
}

# Save the current grant; restore it even when the regression check fails.
$appOps = Invoke-Adb shell /system/bin/cmd appops get $package MANAGE_EXTERNAL_STORAGE
$previousMode = 'default'
if ($appOps -match '(?m)^MANAGE_EXTERNAL_STORAGE:\s*(allow|ignore|deny|default|foreground)\b') {
    $previousMode = $Matches[1]
}
$previousUidMode = 'default'
if ($appOps -match 'Uid mode: MANAGE_EXTERNAL_STORAGE:\s*(allow|ignore|deny|default|foreground)\b') {
    $previousUidMode = $Matches[1]
}
$since = (Invoke-Adb shell date '+%m-%d_%H:%M:%S.000').Trim().Replace('_', ' ')

try {
    Invoke-Adb shell am force-stop $package | Out-Null
    Invoke-Adb shell /system/bin/cmd appops set --uid $package MANAGE_EXTERNAL_STORAGE ignore | Out-Null
    # Pass one shell command so URLs containing query separators remain intact.
    $quotedUrl = "'" + $Url.Replace("'", "'\''") + "'"
    Invoke-Adb shell "am start -W -n $component -a android.intent.action.VIEW -d $quotedUrl" | Out-Null

    $sawPlayer = $false
    for ($i = 0; $i -lt 30; $i++) {
        Start-Sleep -Seconds 1
        $activities = Invoke-Adb shell dumpsys activity activities
        $top = ($activities -split "`n" | Where-Object { $_ -match 'topResumedActivity=' } | Select-Object -First 1)
        if ($top -match 'AppManageExternalStorageActivity|ManageExternalStorageActivity') {
            throw 'File permission settings interrupted playback.'
        }
        if ($top -match "$package/com\.fongmi\.android\.tv\.ui\.activity\.VideoActivity") { $sawPlayer = $true }
        elseif ($sawPlayer) { throw "Player unexpectedly left the foreground: $top" }
    }
    if (!$sawPlayer) { throw 'Network video did not reach VideoActivity.' }

    $events = Invoke-Adb logcat -d -b events -T $since
    if ($events -match 'android.settings.MANAGE_(APP_)?ALL_FILES_ACCESS_PERMISSION') {
        throw 'All-files settings were launched during the check.'
    }
    $crashes = Invoke-Adb logcat -d -b crash -T $since
    if ($crashes -match [regex]::Escape($package)) { throw $crashes }
    Write-Output 'PASS: network player stayed foreground for 30 seconds without all-files permission or a permission settings launch.'

    Invoke-Adb shell "am start -W -n $component -a android.intent.action.VIEW -d file:///sdcard/Download/permission-check.mp4" | Out-Null
    $sawFilePermission = $false
    for ($i = 0; $i -lt 15; $i++) {
        Start-Sleep -Seconds 1
        $activities = Invoke-Adb shell dumpsys activity activities
        if ($activities -match 'topResumedActivity=.*AppManageExternalStorageActivity') { $sawFilePermission = $true; break }
    }
    if (!$sawFilePermission) { throw 'Explicit local file request lost its permission prompt.' }
    Write-Output 'PASS: explicit local file access still requests permission.'
} finally {
    Invoke-Adb shell /system/bin/cmd appops set $package MANAGE_EXTERNAL_STORAGE $previousMode | Out-Null
    Invoke-Adb shell /system/bin/cmd appops set --uid $package MANAGE_EXTERNAL_STORAGE $previousUidMode | Out-Null
    if ($sawFilePermission) { Invoke-Adb shell input keyevent KEYCODE_BACK | Out-Null }
}
