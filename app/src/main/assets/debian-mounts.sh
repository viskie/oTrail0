# The Android host passes trusted paths as separate arguments.
proot=$1
app_data=$2
phone=$3
shift 3
if [ -n "$phone" ] && [ -d "$phone" ]; then
    set -- -b "$phone:/mnt/phone" "$@"
fi
exec "$proot" -b "$app_data:/mnt/app-data" "$@"
