#Requires -Version 7
<#
.SYNOPSIS
    Copies role icons and backgrounds from the TheTome app into the static files of the server.
.DESCRIPTION
    The asset folder mirrors the app: new and changed images are copied, images that no longer
    exist in the app are removed. The icon key in the protocol is the file name without .webp.
    The images belong to their rights holders, keep the server repository private.
.PARAMETER AppRepo
    Path to the TheTome app repository. By default it lies next to this repository.
#>
param(
    [string]$AppRepo = (Join-Path $PSScriptRoot '../../TheTome')
)

$ErrorActionPreference = 'Stop'
$patterns = 'icon_*.webp', 'bg_*.webp', 'moon.webp', 'clouds.webp'

$source = Join-Path $AppRepo 'app/src/main/res/drawable'
if (-not (Test-Path $source -PathType Container)) {
    throw "No drawables in '$source'. Pass the app repository path: -AppRepo <path>"
}
$target = Join-Path $PSScriptRoot '../src/main/resources/static/assets'
$null = New-Item -ItemType Directory -Force $target

$wanted = @(Get-ChildItem $source -File | Where-Object { $name = $_.Name; $patterns | Where-Object { $name -like $_ } })
if (-not ($wanted.Name -like 'icon_*')) {
    # never wipe the assets because of a wrong or broken source folder
    throw "No role icons in '$source', nothing was changed"
}

$added = 0; $updated = 0; $removed = 0
foreach ($file in $wanted) {
    $copy = Join-Path $target $file.Name
    if (-not (Test-Path $copy)) { $added++ }
    elseif ((Get-FileHash $copy).Hash -ne (Get-FileHash $file.FullName).Hash) { $updated++ }
    else { continue }
    Copy-Item $file.FullName $copy
}

foreach ($file in Get-ChildItem $target -File -Filter '*.webp') {
    if ($file.Name -notin $wanted.Name) {
        Remove-Item $file.FullName
        $removed++
    }
}

$size = (Get-ChildItem $target -File | Measure-Object Length -Sum).Sum / 1MB
"Assets: $($wanted.Count) files, $($size.ToString('0.0')) MB (added $added, updated $updated, removed $removed)"
