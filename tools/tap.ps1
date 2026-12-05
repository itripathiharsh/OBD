# Tap a UI element by its visible text using the uiautomator accessibility tree.
# Usage: .\tools\tap.ps1 "Try demo mode"
param([Parameter(Mandatory = $true)][string]$Text)

$adb = "D:\dev\android-sdk\platform-tools\adb.exe"

& $adb shell uiautomator dump /sdcard/ui.xml | Out-Null
$xml = ""
# The accessibility tree is unavailable while a transition is running, so retry briefly.
for ($attempt = 0; $attempt -lt 20; $attempt++) {
    $xml = (& $adb shell cat /sdcard/ui.xml) -join ""
    if ($xml.Contains("<hierarchy") -and $xml.Contains($Text)) { break }
    Start-Sleep -Milliseconds 700
    & $adb shell uiautomator dump /sdcard/ui.xml | Out-Null
}

if (-not $xml.Contains($Text)) {
    Write-Output "NOT FOUND: $Text"
    exit 1
}

$doc = [xml]$xml
$nodes = $doc.SelectNodes("//node")
foreach ($node in $nodes) {
    if ($node.text -ne $Text) { continue }
    $bounds = $node.bounds
    if ($bounds -match '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') {
        $x = ([int]$matches[1] + [int]$matches[3]) / 2
        $y = ([int]$matches[2] + [int]$matches[4]) / 2
        & $adb shell input tap ([int]$x) ([int]$y) | Out-Null
        Write-Output "TAPPED: $Text at $([int]$x),$([int]$y)"
        exit 0
    }
}
Write-Output "NO BOUNDS: $Text"
exit 1
