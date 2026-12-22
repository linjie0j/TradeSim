#!/usr/bin/env python3
import re
import sys

for line in sys.stdin:
    line = re.sub(r'(?i)((?:authorization|proxy-authorization|set-cookie|cookie)\s*[:=]\s*)[^\r\n]*', r'\1[REDACTED]', line)
    line = re.sub(r'(?i)\b(Bearer|Basic)\s+[A-Za-z0-9._~+/=-]+', r'\1 [REDACTED]', line)
    line = re.sub(r'(?i)((?:password|secret|authorization|cookie|token)\s*[:=]\s*)[^\s,;]+', r'\1[REDACTED]', line)
    line = re.sub(r'\beyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\b', '[REDACTED-JWT]', line)
    sys.stdout.write(line)
