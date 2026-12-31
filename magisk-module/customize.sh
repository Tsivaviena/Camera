SKIPUNZIP=0
ui_print "- Installation du module TucanaCam (priv-app + hiddenapi)"
ui_print "- Verifiez apres redemarrage : dumpsys package com.tucana.camera | grep grantedPermissions"
set_perm_recursive "$MODPATH/system/priv-app" 0 0 0755 0644
set_perm_recursive "$MODPATH/system/etc" 0 0 0755 0644
