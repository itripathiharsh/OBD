# Tap the "Start" button on the same row as the scenario text.
# Compose flattens the semantics tree, so rows are not reliable ancestors. The row title and its
# Start button share a vertical band, so we pick the Start node with the closest Y centre.
param([Parameter(Mandatory = $true)][string]$Text)

$adb = "D:\dev\android-sdk\platform-tools\adb.exe"

function Get-Xml {
    & $adb shell uiautomator dump /sdcard/ui.xml | Out-Null
    return ((& $adb shell cat /sdcard/ui.xml) -join "")
}

function Rect($node) {
    if ($node.bounds -match '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') {
        return [pscustomobject]@{
            X1 = [int]$matches[1]; Y1 = [int]$matches[2]
            X2 = [int]$matches[3]; Y2 = [int]$matches[4]
            CX = ([int]$matches[1] + [int]$matches[3]) / 2
            CY = ([int]$matches[2] + [int]$matches[4]) / 2
        }
    }
    return $null
}

$xml = ""
for ($i = 0; $i -lt 20; $i++) {
    $xml = Get-Xml
    if ($xml.Contains($Text) -and $xml.Contains("Start")) { break }
    Start-Sleep -Milliseconds 700
}

$doc = [xml]$xml
$targetNode = $doc.SelectNodes("//node") | Where-Object { $_.text -and $_.text.Contains($Text) } | Select-Object -First 1
if (-not $targetNode) { Write-Output "NOT FOUND: $Text"; exit 1 }
$target = Rect $targetNode

$best = $null
$bestDelta = 10000
foreach ($node in $doc.SelectNodes("//node")) {
    if ($node.text -ne "Start") { continue }
    $r = Rect $node
    if (-not $r) { continue }
    $delta = [math]::Abs($r.CY - $target.CY)
    if ($delta -lt $bestDelta) { $bestDelta = $delta; $best = $r }
}

if (-not $best -or $bestDelta -gt 120) {
    Write-Output "NO MATCHING START (delta=$bestDelta): $Text"
    exit 1
}

& $adb shell input tap ([int]$best.CX) ([int]$best.CY) | Out-Null
Write-Output "STARTED: $Text (delta=$bestDelta) at $([int]$best.CX),$([int]$best.CY)"
