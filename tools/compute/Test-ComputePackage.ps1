[CmdletBinding()]
param([string]$Jar, [string]$Repository = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path)

$ErrorActionPreference = 'Stop'
$base = Join-Path $Repository 'VLStream-Cloud-Backend-Server/vls-stream'
$admin = Join-Path $base 'ruoyi-admin'
$source = Get-Content -LiteralPath "$admin/src/main/resources/application.yml" -Raw
$pom = Get-Content -LiteralPath "$admin/pom.xml" -Raw
if ($pom.Contains('embed-compute-billing') -or !$pom.Contains('private/compute-billing/**')) {
    throw 'Build must exclude private merchant credentials.'
}
function Test-ComputeSettings([string]$Settings) {
    foreach ($marker in @('VLS_BILLING_BASE_URL:https://workup.oortcloudsmart.com:2443/bus/apaas-newapi}',
        'VLS_BILLING_MERCHANT_ID:mch_261204172853mkNJ}', 'VLS_BILLING_API_KEY:}', 'VLS_COMPUTE_EXECUTION_APP_ID:}',
        'VLS_COMPUTE_EXECUTION_SECRET:}', 'optional:file:/run/secrets/vls-managed.yml')) {
        if (!$Settings.Contains($marker)) { throw 'Missing hosted wallet or execution defaults.' }
    }
    if ($Settings.Contains('classpath:private/compute-billing/')) { throw 'Legacy private import still enabled.' }
}
Test-ComputeSettings $source
if ($Jar) {
    $zip = [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $Jar).Path)
    try {
        if ($zip.Entries.FullName -match '(^|/)(private/compute-billing/|vls-managed\.yml$)') { throw 'Private resource in artifact.' }
        $filter = 'BOOT-INF/classes/com/ruoyi/web/controller/compat/tenant/WorkUpWalletFilter.class'
        if (!$zip.GetEntry($filter)) { throw 'Missing WorkUp wallet endpoint.' }
        $reader = [IO.StreamReader]::new($zip.GetEntry('BOOT-INF/classes/application.yml').Open())
        try { Test-ComputeSettings $reader.ReadToEnd() } finally { $reader.Dispose() }
        $modules = @($zip.Entries | Where-Object FullName -Match '^BOOT-INF/lib/ruoyi-vlstream-[^/]+\.jar$')
        if ($modules.Count -ne 1) { throw 'Missing compute module.' }
        $module = [IO.Compression.ZipArchive]::new($modules[0].Open())
        try {
            $path = 'com/ruoyi/vlstream/test/vlstream/compute'
            if (!$module.GetEntry("$path/WorkUpPublicMarket.class")) { throw 'Public directory support missing.' }
            $reader = [IO.StreamReader]::new($module.GetEntry("$path/UnifiedComputeCatalog.class").Open(), [Text.Encoding]::Latin1)
            try {
                if (!$reader.ReadToEnd().Contains('X-Vls-Execution-Key')) { throw 'Missing independent execution authentication.' }
            } finally { $reader.Dispose() }
        } finally { $module.Dispose() }
    } finally { $zip.Dispose() }
    Write-Output 'COMPUTE_JAR:PASS'
}
Write-Output 'COMPUTE_DEFAULTS:PASS'
