# What Cockpit changes on the box

Commands are run from `adb shell`. `10` is the Android user apps run under on the box; adjust it if yours differs.

## Always

| Change | How long it lasts | Undo |
|---|---|---|
| Notification listener granted to Cockpit | Until revoked | `cmd notification disallow_listener io.github.lebruntho.cockpit/io.github.lebruntho.cockpit.notif.NotifListener` |
| "Draw over other apps" granted to Cockpit | Until uninstalled | Uninstall |
| Android heads-up banners off while Cockpit shows notifications | Restored when the helper exits after 15 idle minutes | `settings put global heads_up_notifications_enabled 1` |
| Android status bar emptied | Until reboot | Reboot |
| Picture-in-Picture off for known video apps | Permanent | `appops set --user 10 <package> PICTURE_IN_PICTURE allow` |
| Screenmate sidebar hidden, because it holds CAN commands | Permanent, rechecked every 5 s | Uninstall, then `settings put global screenmate_sidebar_visible 1` |
| GPU minimum clock raised while Cockpit is on screen | Restored on leaving | Reboot |
| CarPlay app preferences (autostart, resolution), only if you use CarPlay in Cockpit | Permanent | Clear the CarPlay app's data (this also removes its pairings) |

## Only with ⚙ > Advanced > "System tweaks" (off by default)

| Change | How long it lasts | Undo |
|---|---|---|
| **Wi-Fi client turned off when CarPlay starts**, so the hotspot can use 5 GHz. Internet then needs a SIM | Until turned back on | `svc wifi enable` |
| **Camera/microphone indicator hidden** (the Tesla image arrives as a camera) | Restored at the next helper start with the option off | `device_config delete privacy camera_mic_icons_enabled` |
| Compositor allowed on all cores, CPU minimum clocks raised while Cockpit is on screen | Restored on leaving | Reboot |
| 96 cached processes | Permanent | `device_config delete activity_manager max_cached_processes` |
| Animations at 0.5× | Permanent | `settings put global <name> 1` for `window_animation_scale`, `transition_animation_scale` and `animator_duration_scale` |
| Free orientation forced for Messenger and CastBay | Permanent | `am compat reset-all <package>` |
| Play Store notifications off | Permanent | `appops set --user 10 com.android.vending POST_NOTIFICATION allow` |

Turning the option off stops Cockpit from applying these changes again. It does not undo the permanent ones.
