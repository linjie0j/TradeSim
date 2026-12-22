param(
    [ValidatePattern('^[A-Za-z0-9_.-]+$')][string]$SshAlias = 'tradesim-server',
    [Parameter(Mandatory)][ValidatePattern('^/etc/tradesim/[A-Za-z0-9_.-]+\.env$')][string]$TargetEnvironment
)
$ErrorActionPreference = 'Stop'
& ssh -o BatchMode=yes $SshAlias "/opt/tradesim/current/deploy/scripts/update.sh $TargetEnvironment"
exit $LASTEXITCODE
