# 把 dist 里的清单合并进本机 request-plugins.json。
# 默认不改变已启用状态：新装的插件都是“待启用”，需要在「设置 → 插件」勾选。
# 兼容 Windows PowerShell 5.1 与 PowerShell 7。
param(
  [string]$Workspace = (Join-Path $env:APPDATA 'com.mrfeng.kivotoschat.desktop'),
  [switch]$Enable
)
$ErrorActionPreference = 'Stop'
$dist = Join-Path $PSScriptRoot 'dist'
$target = Join-Path $Workspace 'request-plugins.json'
if (-not (Test-Path $Workspace)) { throw "找不到工作区目录：$Workspace" }
if (-not (Test-Path $dist)) { throw "找不到 dist，先运行 node plugins/deepseek-armor/build.mjs" }

$items = @()
if (Test-Path $target) {
  $raw = Get-Content -Raw -Encoding utf8 $target
  if ($raw -and $raw.Trim()) {
    $parsed = $raw | ConvertFrom-Json
    if ($parsed -isnot [array]) { throw "$target 不是插件数组，未做改动" }
    $items = @($parsed)
  }
  $backup = "$target.bak-" + (Get-Date -Format 'yyyyMMdd-HHmmss')
  Copy-Item $target $backup
  Write-Host "已备份 $backup"
}

foreach ($file in (Get-ChildItem $dist -Filter '*.json' | Sort-Object Name)) {
  $manifest = Get-Content -Raw -Encoding utf8 $file.FullName | ConvertFrom-Json
  $id = $manifest.id
  $existing = $items | Where-Object { $_.manifest.id -eq $id } | Select-Object -First 1
  if ($existing) {
    $existing.manifest = $manifest
    if ($Enable) { $existing.enabled = $true }
    $state = '待启用'
    if ($existing.enabled) { $state = '已启用' }
    Write-Host "$id（更新，$state）"
  }
  else {
    $items = @($items) + [pscustomobject]@{ manifest = $manifest; enabled = [bool]$Enable }
    $state = '待启用'
    if ($Enable) { $state = '已启用' }
    Write-Host "$id（新增，$state）"
  }
}

if ($items.Count -gt 32) { throw "合并后超过 32 份插件上限，未写入" }
# 逐条序列化再拼接：5.1 的 ConvertTo-Json 会把单元素数组降级成对象。
$parts = @()
foreach ($row in $items) { $parts += (ConvertTo-Json -InputObject $row -Depth 32 -Compress) }
$json = '[' + ($parts -join ',') + ']'
[System.IO.File]::WriteAllText($target, $json, (New-Object System.Text.UTF8Encoding($false)))
Write-Host "已写入 $target（共 $($items.Count) 份插件）"
Write-Host "回到应用后离开再进入「设置 → 插件」刷新列表，勾选要用的那一份。"
