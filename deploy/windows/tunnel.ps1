param(
    [ValidatePattern('^[A-Za-z0-9_.-]+$')][string]$SshAlias = 'tradesim-server',
    [ValidateRange(1024, 65535)][int]$Port = 18080
)
$ErrorActionPreference = 'Stop'
Write-Host "Open http://localhost:$Port after the SSH connection is established. Keep this session running."
& ssh -o ExitOnForwardFailure=yes -o ServerAliveInterval=30 -N -L "127.0.0.1:${Port}:127.0.0.1:${Port}" $SshAlias
exit $LASTEXITCODE
