param(
    [ValidatePattern('^[A-Za-z0-9_.-]+$')][string]$SshAlias = 'tradesim-server',
    [ValidateSet('tradesim-backend', 'tradesim-nginx', 'tradesim-mysql')][string]$Service = 'tradesim-backend',
    [ValidateRange(1, 9999)][int]$Lines = 100,
    [ValidatePattern('^[0-9]{1,5}[smh]$')][string]$Since = '1h'
)
$ErrorActionPreference = 'Stop'
& ssh -o BatchMode=yes $SshAlias "/opt/tradesim/current/deploy/scripts/logs.sh $Service $Lines $Since"
exit $LASTEXITCODE
