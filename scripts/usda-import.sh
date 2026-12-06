#!/usr/bin/env bash
# Rebuilds the bundled USDA food file (android/app/src/main/assets/usda/).
# Downloads the USDA SR Legacy CSV (6 MB, public domain) once into data/usda-raw/, then converts it.
# Run this after editing data/usda-aliases-hu.tsv; the app re-imports when the file changes.
set -euo pipefail
cd "$(dirname "$0")/.."
. "$HOME/.cargo/env"

NAME=FoodData_Central_sr_legacy_food_csv_2018-04
RAW=data/usda-raw
if [ ! -f "$RAW/$NAME/food.csv" ]; then
    mkdir -p "$RAW"
    echo "==> Downloading $NAME.zip from fdc.nal.usda.gov"
    curl -fL -o "$RAW/sr_legacy.zip" "https://fdc.nal.usda.gov/fdc-datasets/$NAME.zip"
    unzip -oq "$RAW/sr_legacy.zip" -d "$RAW"
fi
cargo run -q --release -p usda-import -- "$RAW/$NAME" data/usda-aliases-hu.tsv android/app/src/main/assets/usda
