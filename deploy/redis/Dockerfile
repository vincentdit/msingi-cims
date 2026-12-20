# b434: the official Redis image with Alpine's security updates applied. Its busybox lagged behind three fixed CVEs in December
# 2026 (CVE-2026-124747, CVE-2026-140044, CVE-2026-38754); the deploy rebuilds this on a fresh base once a week, like the proxy.
FROM redis:7.4-alpine
RUN apk upgrade --no-cache
