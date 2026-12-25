#!/system/bin/sh
FILE="$AIDE_PROJECT_DIR/app/build.gradle"

# Leer el versionCode actual
CURRENT=$(grep -E "versionCode[[:space:]]+[0-9]+" "$FILE" | grep -oE "[0-9]+" | head -n 1)

if [ -n "$CURRENT" ]; then
    NEXT=$((CURRENT + 1))
    # Reemplazar versionCode y versionName en el archivo
    sed -i -E "s/(versionCode[[:space:]]+)[0-9]+/\1$NEXT/" "$FILE"
    sed -i -E "s/(versionName[[:space:]]+\"1\.0\.)[0-9]+\"/\1$NEXT\"/" "$FILE"
    echo "Revision actualizada a: 1.0.$NEXT (versionCode $NEXT)"
else
    echo "No se encontro versionCode en $FILE"
fi
