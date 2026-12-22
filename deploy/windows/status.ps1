param([ValidatePattern('^[A-Za-z0-9_.-]+$')][string]$SshAlias = 'tradesim-server')
$ErrorActionPreference = 'Stop'
& ssh -o BatchMode=yes $SshAlias '/opt/tradesim/current/deploy/scripts/healthcheck.sh'
exit $LASTEXITCODE
