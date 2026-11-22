#!/system/bin/sh
# Damages the records file the way a storage fault would (run with run-as inside the app data dir).
rm -f databases/adone.db-wal databases/adone.db-shm
dd if=/dev/urandom of=databases/adone.db bs=4096 seek=1 count=12 conv=notrunc 2>/dev/null
printf garbage | dd of=databases/adone.db bs=1 seek=0 conv=notrunc 2>/dev/null
echo done
