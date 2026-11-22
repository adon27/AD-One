#!/system/bin/sh
# Damages the settings file, the problem journal and the guard preferences.
dd if=/dev/urandom of=files/datastore/adone_settings.preferences_pb bs=512 count=3 2>/dev/null
echo "{{{not json" > files/diagnostics/journal.json
echo "<<<not xml" > shared_prefs/resilience.xml
echo done
