param([string]$Server = 'tcp:127.0.0.1,1433')
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    & sqlcmd -S $Server -E -C -b -f 65001 -i install.sql
    if ($LASTEXITCODE -ne 0) { throw 'SQL Server installation failed.' }
} finally { Pop-Location }
