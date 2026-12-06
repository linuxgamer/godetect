#!/usr/bin/env pwsh
<#
.SYNOPSIS
    Pushes the TF2 files the 3D player needs from a PC install onto an Android
    device, straight into the app's external files directory.

.DESCRIPTION
    The app reads the same layout as a normal TF2 install:

        <app files>/tf2/tf/*_dir.vpk        (+ _000.vpk chunks)
        <app files>/tf2/tf/maps/<map>.bsp
        <app files>/tf2/hl2/*_dir.vpk

    This is much smaller than Settings -> 3D player assets, which copies every
    VPK (including sound, ~19 GB) and every map (~10 GB), about 29 GB in total.

    The default here is the small set that gets the player drawing:

        tf2_misc*.vpk    2.2 GB   models, materials (.vmt), scripts
        hl2_misc*.vpk   0.45 GB   shared HL2 models/materials
        tf/maps/*.bsp   25-140 MB each, the maps you name

    Note that TF's .vtf texture pixels all live in tf2_textures (12.5 GB), not
    in tf2_misc, so with only the default set the map draws (official maps pack
    their own materials) but player and weapon models have no textures. Add
    -IncludeTextures for a faithful picture. -IncludeHl2Textures and
    -IncludeSound are only needed for HL2 props and audio (audio is a silent
    stub in the Android build, so sound is not needed today).

.EXAMPLE
    ./tools/push-tf2-assets.ps1 -Maps cp_badlands,pl_upward

.EXAMPLE
    ./tools/push-tf2-assets.ps1 -IncludeTextures -AllMaps -Serial R58M123ABC

.EXAMPLE
    ./tools/push-tf2-assets.ps1 -Maps cp_badlands -DryRun
#>
[CmdletBinding()]
param(
    [string]$Tf2Dir = 'D:\SteamLibrary\steamapps\common\Team Fortress 2',
    [string]$Package = 'dev.godetect.tf2demo',
    # Map name(s) without the .bsp suffix. Empty means: whatever is already there.
    [string[]]$Maps = @(),
    [switch]$AllMaps,
    [switch]$IncludeTextures,
    [switch]$IncludeHl2Textures,
    [switch]$IncludeSound,
    [switch]$Fresh,          # delete the app's tf2 folder first
    [switch]$DryRun,
    [string]$Serial = '',
    [string]$Adb = 'adb'
)

$ErrorActionPreference = 'Stop'

function Fail([string]$message) {
    Write-Host "error: $message" -ForegroundColor Red
    exit 1
}

function Format-Size([double]$bytes) {
    if ($bytes -lt 1GB) { return ('{0:N0} MB' -f ($bytes / 1MB)) }
    return ('{0:N2} GB' -f ($bytes / 1GB))
}

# ---------------------------------------------------------------- source files

if (-not (Test-Path (Join-Path $Tf2Dir 'tf'))) { Fail "no tf/ folder under '$Tf2Dir'" }
if (-not (Test-Path (Join-Path $Tf2Dir 'hl2'))) { Fail "no hl2/ folder under '$Tf2Dir'" }

$plan = [System.Collections.Generic.List[object]]::new()

function Add-Group([string]$pattern, [string]$destDir) {
    $files = Get-ChildItem -Path $pattern -File -ErrorAction SilentlyContinue
    foreach ($file in $files) {
        $plan.Add([pscustomobject]@{
            Source = $file.FullName
            Group = $destDir
            Relative = "$destDir/$($file.Name)"
            Size = $file.Length
        })
    }
    return $files
}

$misc = Add-Group (Join-Path $Tf2Dir 'tf\tf2_misc*.vpk') 'tf'
if (-not $misc) { Fail "no tf2_misc_dir.vpk found in $Tf2Dir\tf" }

$null = Add-Group (Join-Path $Tf2Dir 'hl2\hl2_misc*.vpk') 'hl2'
if (-not (Get-ChildItem (Join-Path $Tf2Dir 'hl2') -Filter 'hl2_misc_dir.vpk' -File -ErrorAction SilentlyContinue)) {
    Fail "no hl2_misc_dir.vpk found in $Tf2Dir\hl2 (the loader needs at least one VPK in hl2/)"
}

if ($IncludeTextures) {
    $null = Add-Group (Join-Path $Tf2Dir 'tf\tf2_textures*.vpk') 'tf'
}
if ($IncludeHl2Textures) {
    $null = Add-Group (Join-Path $Tf2Dir 'hl2\hl2_textures*.vpk') 'hl2'
}
if ($IncludeSound) {
    $null = Add-Group (Join-Path $Tf2Dir 'tf\tf2_sound*.vpk') 'tf'
    $null = Add-Group (Join-Path $Tf2Dir 'hl2\hl2_sound*.vpk') 'hl2'
}

$mapFiles = Get-ChildItem (Join-Path $Tf2Dir 'tf\maps') -Filter '*.bsp' -File -ErrorAction SilentlyContinue
if ($AllMaps) {
    foreach ($map in $mapFiles) {
        $plan.Add([pscustomobject]@{ Source = $map.FullName; Group = 'tf/maps'; Relative = "tf/maps/$($map.Name)"; Size = $map.Length })
    }
}
elseif ($Maps.Count -gt 0) {
    # -File passes "a,b" as one string, so split on commas as well.
    $names = $Maps | ForEach-Object { $_ -split ',' } | ForEach-Object { $_.Trim() } | Where-Object { $_ }
    foreach ($name in $names) {
        $leaf = if ($name -like '*.bsp') { $name } else { "$name.bsp" }
        $map = $mapFiles | Where-Object { $_.Name -ieq $leaf } | Select-Object -First 1
        if (-not $map) { Fail "map '$leaf' not found in $Tf2Dir\tf\maps" }
        $plan.Add([pscustomobject]@{ Source = $map.FullName; Group = 'tf/maps'; Relative = "tf/maps/$($map.Name)"; Size = $map.Length })
    }
}
else {
    Write-Host "warning: no -Maps given; only the VPKs are pushed and the app will still say assets are incomplete." -ForegroundColor Yellow
}

$total = ($plan | Measure-Object Size -Sum).Sum
if (-not $total) { $total = 0 }

Write-Host ""
Write-Host "TF2 source : $Tf2Dir"
Write-Host "Files      : $($plan.Count)"
Write-Host "Size       : $(Format-Size $total)"
$plan | Group-Object Group |
    ForEach-Object {
        $groupSize = ($_.Group | Measure-Object Size -Sum).Sum
        Write-Host ("  {0,-12} {1,3} files  {2}" -f $_.Name, $_.Count, (Format-Size $groupSize))
    }
Write-Host ""

$root = "/sdcard/Android/data/$Package/files/tf2"

if ($DryRun) {
    Write-Host "dry run: would push to $root" -ForegroundColor Cyan
    foreach ($item in $plan) {
        Write-Host "  $($item.Source)  ->  $root/$($item.Relative)"
    }
    exit 0
}

# ------------------------------------------------------------------------ adb

$adbPrefix = @()
if ($Serial) { $adbPrefix = @('-s', $Serial) }

if (-not (Get-Command $Adb -ErrorAction SilentlyContinue)) { Fail "adb not found on PATH" }

$devices = & $Adb devices | Select-Object -Skip 1 | Where-Object { $_ -match '\tdevice' }
if (-not $devices) { Fail "no device connected (adb devices is empty; enable USB debugging)" }
if (-not $Serial -and @($devices).Count -gt 1) {
    Fail "more than one device connected; pass -Serial (adb devices)"
}

function Invoke-Adb([string[]]$arguments) {
    $output = & $Adb @adbPrefix @arguments 2>&1
    if ($LASTEXITCODE -ne 0) { Fail "adb $($arguments -join ' ') failed:`n$output" }
    return $output
}

# free space check
$df = Invoke-Adb @('shell', 'df -k /sdcard')
$available = $null
foreach ($line in ($df -split "`n")) {
    $columns = ($line -split '\s+') | Where-Object { $_ }
    # Header is "Filesystem 1K-blocks Used Available Use% Mounted on";
    # the data line is the last one and column 3 (0-based) is available KB.
    if ($columns.Count -ge 4 -and $columns[0] -ne 'Filesystem' -and $columns[3] -match '^\d+$') {
        $available = [double]$columns[3] * 1KB
    }
}
if ($available) {
    Write-Host "Device free space: $(Format-Size $available)"
    if ($available -lt ($total + 256MB)) {
        Fail "not enough free space on the device (need $(Format-Size ($total + 256MB)))"
    }
}

if ($Fresh) {
    Write-Host "Removing $root ..."
    $null = Invoke-Adb @('shell', "rm -rf '$root'")
}

foreach ($dir in 'tf', 'tf/maps', 'hl2') {
    $null = Invoke-Adb @('shell', "mkdir -p '$root/$dir'")
}

$index = 0
foreach ($item in $plan) {
    $index++
    Write-Host ("[{0}/{1}] {2} ({3})" -f $index, $plan.Count, $item.Relative, (Format-Size $item.Size))
    $null = Invoke-Adb @('push', $item.Source, "$root/$($item.Relative)")
}

Write-Host ""
Write-Host "Pushed. Checking what the app sees:" -ForegroundColor Green
& $Adb @adbPrefix shell "ls -1 '$root/tf' | head -n 30"
& $Adb @adbPrefix shell "ls -1 '$root/tf/maps'"
& $Adb @adbPrefix shell "du -sh '$root' 2>/dev/null"

Write-Host @"

Next:
  1. Open the app -> Settings -> 3D player assets. It should say "Assets ready".
     If it says incomplete, the list of missing entries is shown there.
  2. Analyse a demo, then Menu -> 3D player (or the play button on a detection).

Note: the app's Settings -> 3D player assets importer still copies every VPK
and every map (~29 GB) when you use it; this script copies only what the
player actually needs.
"@
