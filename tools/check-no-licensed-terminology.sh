#!/usr/bin/env bash
# Fails if licensed terminology distribution files are committed (docs/CONCEPT-DICTIONARY.md, Appendix A).
# Each site loads these from its own licensed download; the repository holds importers only.
set -euo pipefail
cd "$(git rev-parse --show-toplevel 2>/dev/null || pwd)"
patterns=(
  '*sct2_*'  '*der2_*'  '*SnomedCT_*'          # SNOMED CT RF2 release files
  'mdhier.asc' 'llt.asc' 'pt.asc' 'hlt.asc' 'hlgt.asc' 'soc.asc' '*MedDRA*'   # MedDRA ASCII distribution
  '*icd10*.txt' '*ICD10*' '*icd11*.xml' '*icd11*.json'                       # ICD-10 / ICD-11 classification files
  'Loinc.csv' '*LoincTable*' '*Loinc_*'        # LOINC distribution
)
found=0
for p in "${patterns[@]}"; do
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    echo "Licensed terminology file in the repository: $f"; found=1
  done < <(git ls-files -- "$p" ":(glob)**/$p" 2>/dev/null || find . -path ./node_modules -prune -o -name "$p" -print)
done
if [ "$found" -ne 0 ]; then
  echo "Remove these files: licensed terminologies are loaded at each site from its own download." >&2
  exit 1
fi
echo "No licensed terminology files found."
