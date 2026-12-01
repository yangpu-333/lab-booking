param([string]$Server = 'tcp:127.0.0.1,1433')
$ErrorActionPreference = 'Stop'
$stage = Join-Path $PSScriptRoot ('LabBookingCourse-' + [guid]::NewGuid().ToString('N') + '.bak')
$escapedStage = $stage.Replace("'", "''")
$query = @"
SET NOCOUNT ON;
IF NOT EXISTS(SELECT 1 FROM LabBookingCourse.sys.extended_properties
 WHERE class=0 AND name=N'CourseApplication' AND CONVERT(nvarchar(100),value)=N'LabBookingCourse-v1')
 THROW 50132,N'Unexpected source database.',1;
DECLARE @p nvarchar(4000)=N'$escapedStage';
BACKUP DATABASE LabBookingCourse TO DISK=@p WITH COPY_ONLY, COMPRESSION, CHECKSUM;
RESTORE VERIFYONLY FROM DISK=@p WITH CHECKSUM;
"@
$output = & sqlcmd -S $Server -E -C -b -W -h -1 -Q $query
if ($LASTEXITCODE -ne 0) { throw ('Backup or verification failed. ' + ($output -join ' ')) }
$destination = Join-Path $PSScriptRoot 'LabBookingCourse.bak'
$hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $stage).Hash
Move-Item -LiteralPath $stage -Destination $destination -Force
Write-Output "Verified backup: $destination"
Write-Output "SHA256: $hash"
