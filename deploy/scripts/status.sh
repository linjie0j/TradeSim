#!/usr/bin/env bash
source "$(dirname -- "$0")/common.sh"
compose ps
ids=$(compose ps -q)
if test -n "$ids"; then
    docker stats --no-stream --format 'table {{.Name}}\t{{.CPUPerc}}\t{{.MemUsage}}\t{{.NetIO}}\t{{.BlockIO}}' $ids
    docker inspect -f '{{.Name}} restarts={{.RestartCount}} OOM={{.State.OOMKilled}} memory={{.HostConfig.Memory}} nanoCPU={{.HostConfig.NanoCpus}}' $ids
fi
free -m
df -h / "$TRADESIM_BACKUP_DIR"
