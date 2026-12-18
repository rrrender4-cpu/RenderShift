param(
    [Parameter(Mandatory = $true)]
    [string]$InstallDir,

    [string]$ServiceName = "RenderShiftSqlSync"
)

$ErrorActionPreference = "Stop"
$project = Join-Path $PSScriptRoot "RenderShift.SqlSync.csproj"

New-Item -ItemType Directory -Force -Path $InstallDir | Out-Null
dotnet publish $project --configuration Release --output $InstallDir --nologo

$exe = Join-Path $InstallDir "RenderShift.SqlSync.exe"
$existing = Get-Service -Name $ServiceName -ErrorAction SilentlyContinue
if ($existing) {
    if ($existing.Status -ne "Stopped") {
        Stop-Service -Name $ServiceName
    }
    sc.exe delete $ServiceName | Out-Null
}

sc.exe create $ServiceName binPath= "`"$exe`"" start= auto obj= "NT AUTHORITY\NetworkService" | Out-Null
sc.exe description $ServiceName "RenderShift test snapshot synchronization to SQL Server" | Out-Null
Write-Host "Installed $ServiceName. Configure service environment variables before starting it."
