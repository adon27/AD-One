# Regenerates docs/DATABASE_SCHEMA.md from the newest Room schema export.
$latest = Get-ChildItem "$PSScriptRoot\..\app\schemas\com.adone.app.core.database.AppDatabase\*.json" | Sort-Object { [int]$_.BaseName } | Select-Object -Last 1
python -I "$PSScriptRoot\..\qa\tools\gen_schema_doc.py" $latest.FullName "$PSScriptRoot\..\docs\DATABASE_SCHEMA.md"
