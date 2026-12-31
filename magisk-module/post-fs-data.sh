#!/system/bin/sh
# Ajoute com.tucana.camera aux listes d'acces aux capteurs auxiliaires (IDs 2..14)
# sans ecraser les packages deja autorises par la ROM.

PKG="com.android.camera"

append_prop() {
    PROP="$1"
    CURRENT="$(getprop "$PROP")"
    case ",$CURRENT," in
        *",$PKG,"*)
            # Deja present
            ;;
        *)
            if [ -z "$CURRENT" ]; then
                resetprop "$PROP" "$PKG"
            else
                resetprop "$PROP" "${CURRENT},${PKG}"
            fi
            ;;
    esac
}

append_prop "vendor.camera.aux.packagelist"
append_prop "persist.vendor.camera.privapp.list"
append_prop "camera.aux.packagelist"
