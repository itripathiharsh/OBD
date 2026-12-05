# Scroll a list until the given text is visible, then tap it.
# Usage: .\tools\tap-scroll.ps1 "Petrol · misfire"
param([Parameter(Mandatory = $true)][string]$Text)

$adb = "D:\dev\android-sdk\platform-tools\adb.exe"

function Get-Ui {
    & $adb shell uiautomator dump /sdcard/ui.xml | Out-Null
    return ((& $adb shell cat /sdcard/ui.xml) -join "")
}

for ($attempt = 0; $attempt -lt 25; $attempt++) {
    $xml = Get-Ui
    if ($xml.Contains("<hierarchy") -and $xml.Contains($Text)) {
        $doc = [xml]$xml
        foreach ($node in $doc.SelectNodes("//node")) {
            if (-not $node.text.Contains($Text)) { continue }
            if ($node.bounds -match '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') {
                $x = ([int]$matches[1] + [int]$matches[3]) / 2
                $y = ([int]$matches[2] + [int]$matches[4]) / 2
                & $adb shell input tap ([int]$x) ([int]$y) | Out-Null
                Write-Output "TAPPED: $Text at $([int]$x),$([int]$y)"
                exit 0
            }
        }
    }
    # Swipe up a little and retry.
    & $adb shell input swipe 540 1700 540 1100 250 | Out-Null
    Start-Sleep -Milliseconds 900
}

Write-Output "NOT FOUND: $Text"
exit 1
