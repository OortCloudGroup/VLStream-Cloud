param(
    [string]$Version = "1.2.17",
    [string]$OutputDirectory
)

$ErrorActionPreference = "Stop"
$Root = (Resolve-Path (Join-Path $PSScriptRoot "../..")).Path
$Backend = Join-Path $Root "VLStream-Cloud-Backend-Server/vls-stream"
$Release = Join-Path $Root "deploy/release"
$TunnelRuntime = Join-Path $Release "tunnel-runtime"
$Out = if ($OutputDirectory) { [System.IO.Path]::GetFullPath($OutputDirectory) } else { Join-Path $Root "codex/release-dist" }
$Package = Join-Path $Out "VLStream-Cloud-v$Version"
$Archive = Join-Path $Out "VLStream-Cloud-v$Version.zip"
$Migration = Join-Path $Backend "ruoyi-admin/src/main/resources/db/migration/release"

if ((Test-Path -LiteralPath $Package) -or (Test-Path -LiteralPath $Archive) -or (Test-Path -LiteralPath "$Archive.sha256")) {
    throw "Release output already exists; choose a new OutputDirectory to preserve previous evidence: $Out"
}
New-Item -ItemType Directory -Force -Path $Out | Out-Null
New-Item -ItemType Directory -Force -Path (Join-Path $Package "sql/init"), (Join-Path $Package "sql/upgrade"), (Join-Path $Package "docs") | Out-Null

Copy-Item -LiteralPath (Join-Path $Release "compose.yaml") -Destination $Package
Copy-Item -LiteralPath (Join-Path $Release "compose.external.yaml") -Destination $Package
Copy-Item -LiteralPath (Join-Path $Release "compose.om.yaml") -Destination $Package
Copy-Item -LiteralPath (Join-Path $Release ".env.example") -Destination $Package
Copy-Item -LiteralPath (Join-Path $Release "README.md") -Destination $Package
Copy-Item -LiteralPath (Join-Path $Release "README.zh-CN.md") -Destination $Package
Copy-Item -LiteralPath (Join-Path $Root "docs/OM_CONVERSION.md") -Destination (Join-Path $Package "docs/OM_CONVERSION.md")
Copy-Item -LiteralPath (Join-Path $Backend "deploy/COMPUTE_BILLING.md") -Destination (Join-Path $Package "docs/COMPUTE_BILLING.md")
foreach ($file in @(
    "10-oortcloud-workflowforms-vls.sql",
    "11-vls-local-user-system-seed.sql",
    "20-create-wvp-database.sh",
    "21-import-ry-wvp.sh",
    "21-ry-wvp.sql.inc"
)) {
    Copy-Item -LiteralPath (Join-Path $Release "sql/init/$file") -Destination (Join-Path $Package "sql/init")
}
if (Test-Path -LiteralPath $TunnelRuntime) {
    Copy-Item -LiteralPath $TunnelRuntime -Destination (Join-Path $Package "tunnel-runtime") -Recurse
}

$migrations = Get-ChildItem -LiteralPath $Migration -File -Filter "*.sql" | Sort-Object Name
if ($migrations.Count -eq 0) {
    throw "No Flyway migrations were found: $Migration"
}
for ($index = 0; $index -lt $migrations.Count; $index++) {
    $destination = Join-Path $Package ("sql/upgrade/{0:D2}-{1}" -f (30 + $index), $migrations[$index].Name)
    Copy-Item -LiteralPath $migrations[$index].FullName -Destination $destination
}

Compress-Archive -Path $Package -DestinationPath $Archive -CompressionLevel Optimal
$Hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $Archive).Hash.ToLowerInvariant()
Set-Content -LiteralPath "$Archive.sha256" -Value "$Hash  $(Split-Path -Leaf $Archive)" -Encoding ascii
Write-Output $Archive
