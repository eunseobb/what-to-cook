#!/bin/sh
set -eu

# Keep interpolated credential values safe inside JSON.
case "$DEMO_STORAGE_ACCESS_KEY" in
    ''|*[!a-zA-Z0-9_-]*) echo "Invalid DEMO_STORAGE_ACCESS_KEY format" >&2; exit 1 ;;
esac
case "$DEMO_STORAGE_SECRET_KEY" in
    ''|*[!a-zA-Z0-9_-]*) echo "Invalid DEMO_STORAGE_SECRET_KEY format" >&2; exit 1 ;;
esac

umask 077
cat > /etc/s3.json <<EOF
{"identities":[
  {"name":"demo-app","credentials":[{"accessKey":"$DEMO_STORAGE_ACCESS_KEY","secretKey":"$DEMO_STORAGE_SECRET_KEY"}],
   "actions":["Read:whattocook-demo-images","Write:whattocook-demo-images","List:whattocook-demo-images"]},
  {"name":"anonymous","actions":["Read:whattocook-demo-images"]}
]}
EOF
exec weed server -dir=/data -master.volumeSizeLimitMB=1024 -volume.max=100 -s3 -s3.port=9000 -s3.config=/etc/s3.json
