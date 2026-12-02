// hooks/unlock_booking.js
// VOYAH H53 (monza) — Production-Verified OEM Scheduled Charging & Trip Reservation Unlock
// Target: com.voyah.car (/vendor/app/LY_Car/LY_Car.apk), firmware 2.1.4.80
//
// Features Unlocked:
//   1. Scheduled Charging & Trip Reservation controls (ElectricFragmentN)
//   2. Contextual CarTypeUtil.is53Y() bypass (preserves Russian language & TimeZone selector)
//   3. Local account bypass for cloud-gated booking controls (no Chinese cloud login required)
//   4. Russian UI polish & typo cleanup ("заряжа" -> "Зарядка", "На следующий день." -> "На следующий день",
//      start time display formatting, short radio/label text)
//
// Safety & Crash Guards:
//   - Fail-Safe Killswitch: aborts immediately if /data/local/tmp/voyah_safe_mode exists
//   - OEM NPE Crash Guards for clearAnimation() in LightingFragmentN, DrivingModeFragmentN, ElectricFragmentN
//   - Strict try/catch boundaries with graceful OEM fallbacks on every hook

'use strict';

Java.perform(function () {
    console.log("[*] ================================================================");
    console.log("[*] VOYAH H53: Initializing Unlock Booking & Stability Hook...");
    console.log("[*] ================================================================");

    // =========================================================================
    // FAIL-SAFE KILLSWITCH (Zero Bootloop & Safe-Mode Protection)
    // =========================================================================
    try {
        var FileCls = Java.use("java.io.File");
        if (FileCls.$new("/data/local/tmp/voyah_safe_mode").exists()) {
            console.warn("[!] SAFE MODE ACTIVE (/data/local/tmp/voyah_safe_mode found).");
            console.warn("[!] Aborting all hooks immediately to protect vehicle stability.");
            return;
        }
    } catch (safeErr) {
        console.error("[-] Error checking safe mode: " + safeErr);
    }

    var StringCls = Java.use("java.lang.String");
    var ViewCls = Java.use("android.view.View");
    var TextViewCls = Java.use("android.widget.TextView");
    var ViewGroupCls = Java.use("android.view.ViewGroup");

    // =========================================================================
    // 1. CRASH GUARD: Stock Fragment clearAnimation() NPE
    // =========================================================================
    // Stock Voyah bug in LY_Car: onStop()/onDestroy() call clearAnimation(),
    // but mBinding is already destroyed/null during Fragment transitions,
    // causing uncaught NullPointerException in Lighting, DrivingMode, and Electric screens.

    // 1a. LightingFragmentN.clearAnimation
    try {
        var LightingFragmentN = Java.use("com.voyah.car.ui.body.LightingFragmentN");
        LightingFragmentN.clearAnimation.implementation = function () {
            try {
                this.stopAnimation();
                if (this.mBinding.value != null) {
                    var b = Java.cast(this.mBinding.value, Java.use("com.voyah.car.databinding.FragmentLightingNBinding"));
                    if (b.imgLightShow.value != null) {
                        b.imgLightShow.value.setBackground(null);
                    }
                }
            } catch (e) {
                console.warn("[-] Intercepted LightingFragmentN.clearAnimation crash: " + e);
            }
        };
        console.log("[+] [CRASH-GUARD] LightingFragmentN.clearAnimation guarded against NPE");
    } catch (e) {
        console.warn("[-] Failed to guard LightingFragmentN: " + e);
    }

    // 1b. DrivingModeFragmentN.clearAnimation
    try {
        var DrivingModeFragmentN = Java.use("com.voyah.car.ui.experience.DrivingModeFragmentN");
        DrivingModeFragmentN.clearAnimation.implementation = function () {
            try {
                this.stopAnimation();
                if (this.mBinding.value != null) {
                    var b = Java.cast(this.mBinding.value, Java.use("com.voyah.car.databinding.FragmentPrefDrivingModeNBinding"));
                    if (b.modeSwitch.value != null) {
                        if (b.modeSwitch.value.imgDriveModeMove.value != null) {
                            b.modeSwitch.value.imgDriveModeMove.value.setBackground(null);
                        }
                        if (b.modeSwitch.value.imgDriveMode.value != null) {
                            b.modeSwitch.value.imgDriveMode.value.setVisibility(0);
                        }
                    }
                }
            } catch (e) {
                console.warn("[-] Intercepted DrivingModeFragmentN.clearAnimation crash: " + e);
            }
        };
        console.log("[+] [CRASH-GUARD] DrivingModeFragmentN.clearAnimation guarded against NPE");
    } catch (e) {
        console.warn("[-] Failed to guard DrivingModeFragmentN: " + e);
    }

    // 1c. ElectricFragmentN.clearAnimation
    try {
        var ElectricFragmentN = Java.use("com.voyah.car.ui.power.ElectricFragmentN");
        ElectricFragmentN.clearAnimation.implementation = function () {
            try {
                if (this.mAnimDrawable.value != null) {
                    this.mAnimDrawable.value.stop();
                    this.mAnimDrawable.value = null;
                }
                if (this.mBinding.value != null) {
                    var b = Java.cast(this.mBinding.value, Java.use("com.voyah.car.databinding.FragmentElectricNBinding"));
                    if (b.imgChargingBatter.value != null) {
                        b.imgChargingBatter.value.setBackground(null);
                    }
                }
                if (this.mPlayAnimTask.value != null) {
                    this.mPlayAnimTask.value.stop();
                    this.mPlayAnimTask.value = null;
                }
            } catch (e) {
                console.warn("[-] Intercepted ElectricFragmentN.clearAnimation crash: " + e);
            }
        };
        console.log("[+] [CRASH-GUARD] ElectricFragmentN.clearAnimation guarded against NPE");
    } catch (e) {
        console.warn("[-] Failed to guard ElectricFragmentN: " + e);
    }

    // =========================================================================
    // 2. CAR TYPE BYPASS (Contextual — Preserves Russian Language & Restores Booking)
    // =========================================================================
    var inTimeFormatLang = false;
    try {
        var CarTypeUtil = Java.use("com.voyah.car.util.CarTypeUtil");
        CarTypeUtil.is53Y.implementation = function () {
            try {
                if (inTimeFormatLang) {
                    return true; // Keep Russian language & TimeZone selector active in TimeFormatLangFragmentN
                }
                return false; // Return false everywhere else to unhide Booking UI
            } catch (err) {
                console.error("[-] Error inside is53Y implementation: " + err);
                return this.is53Y();
            }
        };
        console.log("[+] [CORE] CarTypeUtil.is53Y contextual hook active (Russian preserved + Booking unlocked)");
    } catch (e) {
        console.warn("[-] Failed to hook CarTypeUtil: " + e);
    }

    try {
        var TimeFormatLangFragmentN = Java.use("com.voyah.car.ui.common.display.TimeFormatLangFragmentN");
        TimeFormatLangFragmentN.initView.implementation = function () {
            inTimeFormatLang = true;
            try {
                this.initView();
            } finally {
                inTimeFormatLang = false;
            }
        };
    } catch (e) {
        console.warn("[-] Failed to hook TimeFormatLangFragmentN: " + e);
    }

    // =========================================================================
    // 3. ACCOUNT BYPASS (Unlock scheduled charging without Chinese cloud login)
    // =========================================================================
    try {
        var AccountUtil = Java.use("com.voyah.car.util.AccountUtil");
        AccountUtil.isAccountAvailable.implementation = function () {
            try {
                return true;
            } catch (err) {
                return this.isAccountAvailable();
            }
        };
        console.log("[+] [ACCOUNT] AccountUtil.isAccountAvailable() -> true");
    } catch (e) {
        console.warn("[-] AccountUtil hook error: " + e);
    }

    try {
        var VoyahAccountManager = Java.use("com.voyah.accountmanager.manager.VoyahAccountManager");
        VoyahAccountManager.isLogin.implementation = function () {
            try {
                return true;
            } catch (err) {
                return this.isLogin();
            }
        };
        console.log("[+] [ACCOUNT] VoyahAccountManager.isLogin() -> true");
    } catch (e) {
        console.warn("[-] VoyahAccountManager hook error: " + e);
    }

    try {
        var UserInfo = Java.use("com.voyah.accountmanager.bean.UserInfo");
        UserInfo.getAccountType.implementation = function () {
            try {
                return "1"; // Owner
            } catch (err) {
                return this.getAccountType();
            }
        };
        console.log("[+] [ACCOUNT] UserInfo.getAccountType() -> '1'");
    } catch (e) {
        console.warn("[-] UserInfo hook error: " + e);
    }

    // =========================================================================
    // 4. SCHEDULED CHARGING & TRIP RESERVATION (ElectricFragmentN)
    // =========================================================================
    var cleanElectricFragmentUI = function (fragment) {
        if (fragment == null) return;
        try {
            var root = fragment.getView();
            if (root == null) return;

            // 1. Unhide booking controls container (R.id.ll_booking_charge = 0x7f0a026e)
            var llBooking = root.findViewById(0x7f0a026e);
            if (llBooking != null) {
                Java.cast(llBooking, ViewCls).setVisibility(0);
                var vg = Java.cast(llBooking, ViewGroupCls);
                if (vg.getChildCount() > 1) {
                    var tvSwitch = Java.cast(vg.getChildAt(1), TextViewCls);
                    if (tvSwitch != null) {
                        tvSwitch.setText(StringCls.$new("Планирование зарядки"));
                    }
                }
            }

            // 2. Unhide RadioGroup (R.id.booking_set_group = 0x7f0a008c)
            var setGroup = root.findViewById(0x7f0a008c);
            if (setGroup != null) {
                Java.cast(setGroup, ViewCls).setVisibility(0);
            }

            Java.cast(root, ViewCls).requestLayout();
            Java.cast(root, ViewCls).invalidate();

            // 3. RadioButton 1: Shorten "Зарезервированная зарядка." -> "По расписанию" (0x7f0a0086)
            var rbCharge = root.findViewById(0x7f0a0086);
            if (rbCharge != null) {
                Java.cast(rbCharge, TextViewCls).setText(StringCls.$new("По расписанию"));
            }

            // 4. RadioButton 2: "Встреча" -> "К выезду" (0x7f0a008e)
            var rbTrip = root.findViewById(0x7f0a008e);
            if (rbTrip != null) {
                Java.cast(rbTrip, TextViewCls).setText(StringCls.$new("К выезду"));
            }

            // 5. Shorten "Запланированное время зарядки:" -> "Время зарядки:" (0x7f0a008b)
            var timeItem = root.findViewById(0x7f0a008b);
            if (timeItem != null) {
                var vgTime = Java.cast(timeItem, ViewGroupCls);
                if (vgTime.getChildCount() > 0) {
                    var tvTime = Java.cast(vgTime.getChildAt(0), TextViewCls);
                    if (tvTime != null) {
                        tvTime.setText(StringCls.$new("Время зарядки:"));
                    }
                }
            }

            // 6. Trip Cards (Home / Work): Clean up Chinese terms
            var subIds = [
                [0x7f0a0561, "Зарядка"],
                [0x7f0a0562, "Подогрев батареи"],
                [0x7f0a0564, "Климат салона"],
                [0x7f0a051b, "Зарядка"],
                [0x7f0a051c, "Подогрев батареи"],
                [0x7f0a051e, "Климат салона"]
            ];
            for (var i = 0; i < subIds.length; i++) {
                var v = root.findViewById(subIds[i][0]);
                if (v != null) {
                    Java.cast(v, TextViewCls).setText(StringCls.$new(subIds[i][1]));
                }
            }
        } catch (err) {
            console.error("[-] [CHARGING] Error inside cleanElectricFragmentUI: " + err);
        }
    };

    try {
        var ElectricFragmentN = Java.use("com.voyah.car.ui.power.ElectricFragmentN");

        // Format and display both Day AND Time in bookingChargeBegin (0x7f0a0087)
        ElectricFragmentN.bindBeginTime.implementation = function (strArr) {
            try {
                if (strArr != null && strArr.length >= 2) {
                    var day = strArr[0] ? strArr[0].toString().toLowerCase() : "";
                    var time = strArr[1] ? strArr[1].toString().trim() : "";
                    var dayStr = day.startsWith("в ") ? day : ("в " + day);
                    var formattedText = "Ожидается, что зарядка начнется " + dayStr + " в " + time;

                    var root = this.getView();
                    if (root != null) {
                        var tvBegin = root.findViewById(0x7f0a0087);
                        if (tvBegin != null) {
                            Java.cast(tvBegin, TextViewCls).setText(StringCls.$new(formattedText));
                            return;
                        }
                    }
                }
            } catch (err) {
                console.error("[-] Error inside bindBeginTime: " + err);
            }
            this.bindBeginTime(strArr);
        };

        var wrapElectricRefresh = function (methodName) {
            ElectricFragmentN[methodName].implementation = function () {
                this[methodName]();
                try {
                    cleanElectricFragmentUI(this);
                } catch (err) {
                    console.error("[-] [CHARGING] Error in " + methodName + ": " + err);
                }
            };
        };

        wrapElectricRefresh("initView");
        wrapElectricRefresh("onResume");
        wrapElectricRefresh("notifyBookingGroup");
        wrapElectricRefresh("notifyBookingTrip");
        wrapElectricRefresh("notifyChargeAtTimeUi");

        console.log("[+] [CHARGING] ElectricFragmentN UI & Time hooks registered");
    } catch (e) {
        console.warn("[-] Failed to hook ElectricFragmentN: " + e);
    }

    // =========================================================================
    // 5. RUSSIAN UI TYPO FIXES (Tab Bar & ChargeAtTimeDialog)
    // =========================================================================
    try {
        var PowerManagerFragment = Java.use("com.voyah.car.ui.power.PowerManagerFragment");
        PowerManagerFragment.initTableTitle.implementation = function () {
            this.initTableTitle();
            try {
                var titles = this.mTitles.value;
                if (titles != null && titles.length > 0) {
                    for (var i = 0; i < titles.length; i++) {
                        if (titles[i] != null && titles[i].toString() === "заряжа") {
                            titles[i] = StringCls.$new("Зарядка");
                        }
                    }
                }
            } catch (err) {
                console.error("[-] Error patching PowerManagerFragment.mTitles: " + err);
            }
        };

        var ViewPageTabFragment = Java.use("com.voyah.car.ui.util.ViewPageTabFragment");
        ViewPageTabFragment.setTabSelected.implementation = function (tab) {
            try {
                if (tab != null) {
                    var text = tab.getText();
                    if (text != null && text.toString() === "заряжа") {
                        tab.setText(StringCls.$new("Зарядка"));
                    }
                }
            } catch (err) {}
            this.setTabSelected(tab);
        };

        ViewPageTabFragment.setTabUnselected.implementation = function (tab) {
            try {
                if (tab != null) {
                    var text = tab.getText();
                    if (text != null && text.toString() === "заряжа") {
                        tab.setText(StringCls.$new("Зарядка"));
                    }
                }
            } catch (err) {}
            this.setTabUnselected(tab);
        };

        console.log("[+] [UI] Tab bar typo hooks registered");
    } catch (e) {
        console.warn("[-] Failed to hook Tab Bar: " + e);
    }

    try {
        var ChargeAtTimeDialog = Java.use("com.voyah.car.view.dialog.ChargeAtTimeDialog");
        ChargeAtTimeDialog.onCreate.implementation = function (bundle) {
            this.onCreate(bundle);
            try {
                var nextDay = this.mNextDayView.value;
                if (nextDay != null) {
                    var s = nextDay.getText();
                    if (s != null && s.toString() === "На следующий день.") {
                        nextDay.setText(StringCls.$new("На следующий день"));
                    }
                }
            } catch (err) {
                console.error("[-] Error patching ChargeAtTimeDialog: " + err);
            }
        };
        console.log("[+] [UI] ChargeAtTimeDialog hook registered");
    } catch (e) {
        console.warn("[-] Failed to hook ChargeAtTimeDialog: " + e);
    }

    // =========================================================================
    // 6. LIVE SCAN & REFRESH ACTIVE INSTANCES
    // =========================================================================
    try {
        Java.choose("com.voyah.car.ui.power.ElectricFragmentN", {
            onMatch: function (instance) {
                Java.scheduleOnMainThread(function () {
                    try {
                        cleanElectricFragmentUI(instance);
                        var root = instance.getView();
                        if (root != null) {
                            var beginItem = root.findViewById(0x7f0a0088);
                            if (beginItem != null) {
                                Java.cast(beginItem, ViewCls).setVisibility(0);
                            }
                        }
                    } catch (err) {}
                });
            },
            onComplete: function () {}
        });
    } catch (e) {}

    console.log("[*] ================================================================");
    console.log("[*] Unlock Booking active: «Настройки» -> «Энергия» -> «Зарядка»");
    console.log("[*] ================================================================");
});
