## Shared start of the scripts that use the app's folder. Sets APPDIR and OWNER.
APPDIR='@APP_DIR@'
if [ ! -d "$APPDIR" ]; then
  echo "Thor Rescreen folder not found: $APPDIR"
  echo "Open Thor Rescreen once, then run this script again."
  exit 1
fi
OWNER=$(stat -c %u:%g "$APPDIR")
