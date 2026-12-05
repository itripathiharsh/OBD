# Dump the clickable nodes from the current screen with their bounds.
$adb = "D:\dev\android-sdk\platform-tools\adb.exe"
& $adb shell uiautomator dump /sdcard/ui.xml | Out-Null
$xml = (& $adb shell cat /sdcard/ui.xml) -join ""
$doc = [xml]$xml
foreach ($node in $doc.SelectNodes("//node")) {
    if ($node.clickable -ne "true") { continue }
    $label = $node.text
    if (-not $label) { $label = $node.GetAttribute("content-desc") }
    Write-Output ("{0,-40} {1}" -f $label, $node.bounds)
}
