// hooks/unlock_booking.js
// VOYAH H53 (monza) — Production-Verified OEM Scheduled Charging & Trip Reservation Unlock
// Target: com.voyah.car (/vendor/app/LY_Car/LY_Car.apk), firmware 2.1.4.80
//
// Features Unlocked:
//   1. Scheduled Charging & Trip Reservation controls (ElectricFragmentN)
//   2. Contextual CarTypeUtil.is53Y() bypass (preserves Russian language & TimeZone selector)
//   3. Local account bypass for cloud-gated booking controls (no Chinese cloud login required)
//   4. Background auto-rearm of scheduled booking charging when ECU starts immediate charge
//   5. Russian UI polish & typo cleanup ("заряжа" -> "Зарядка", "На следующий день." -> "На следующий день",
//      start time display formatting, short radio/label text)
//
// Safety & Crash Guards:
//   - Fail-Safe Killswitch: aborts immediately if /data/local/tmp/voyah_safe_mode exists
//   - OEM NPE Crash Guards for clearAnimation() in LightingFragmentN, DrivingModeFragmentN, ElectricFragmentN
//   - Strict try/catch boundaries with graceful OEM fallbacks on every hook

'use strict';

// Optional runtime config & structured logger injected by fridamgrd preamble
var __voyahCfg = (typeof globalThis !== "undefined" && globalThis.__VOYAH_CONFIG__) ? globalThis.__VOYAH_CONFIG__ : {};
var __voyahParams = __voyahCfg.params || {};
var AUTO_REARM_ENABLED = (__voyahParams.autoRearm !== false);

var voyahLog = function (level, tag, msg) {
    if (typeof globalThis !== "undefined" && typeof globalThis.__VOYAH_LOG === "function") {
        globalThis.__VOYAH_LOG(level, tag, msg);
        return;
    }
    if (level === "error") {
        console.error(msg);
    } else if (level === "warn") {
        console.warn(msg);
    } else {
        console.log(msg);
    }
};

Java.perform(function () {
    voyahLog("info", "unlock_booking", "[*] ================================================================");
    voyahLog("info", "unlock_booking", "[*] VOYAH H53: Initializing Unlock Booking & Stability Hook...");
    voyahLog("info", "unlock_booking", "[*] ================================================================");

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
    // 6. AUTO-REARM BOOKING CHARGING (Background ECU Sync)
    // =========================================================================
    // After sleep/reboot when the AC charger is plugged in, the ECU/BMS can start
    // immediate charging (ChargeState 83886151 == 0) despite an active Trip Booking
    // plan until ElectricFragmentN re-sends EnergyInfo/UseCarBook/Set (83886150).
    // This background handler monitors ChargeState and re-arms the active plan
    // automatically without opening the UI, unless the user explicitly clicked
    // "Start charging now" or the scheduled start window has arrived.
    var manualChargeOverride = false;
    var lastRearmTs = 0;
    var rearmAttemptsForSession = 0;

    var maybeRearmBookingCharge = function (triggerSource) {
        try {
            if (manualChargeOverride) {
                return;
            }
            if (rearmAttemptsForSession >= 2) {
                return;
            }
            var nowMs = Date.now();
            if (nowMs - lastRearmTs <= 60000) {
                return;
            }

            var MCP = Java.use("mega.car.MegaCarProperty").getInstance();

            // Check ChargeState (83886151): 0 = actively charging
            var chargeState = MCP.getIntProp(83886151);
            if (chargeState !== 0) {
                return;
            }

            // Read saved booking plans (83886150 = ID_USE_CAR_BOOK)
            var bookProp = MCP.getPropertyRaw(83886150);
            if (bookProp == null || bookProp.getValue() == null) {
                return;
            }
            var bookList = JSON.parse(bookProp.getValue().toString());
            if (!Array.isArray(bookList)) {
                return;
            }

            var activeEntry = null;
            for (var i = 0; i < bookList.length; i++) {
                var item = bookList[i];
                if (item && item.UseCarBookSet === 2 && item.BookChargeSetSts === 2) {
                    activeEntry = item;
                    break;
                }
            }
            if (activeEntry == null || !activeEntry.UseCarBookTime || !Array.isArray(activeEntry.UseCarBookWeekday)) {
                return;
            }

            // Read calculated ECU booking plan (1677721625 = USERBOOKFEEDSTS)
            var feedProp = MCP.getPropertyRaw(1677721625);
            if (feedProp == null || feedProp.getValue() == null) {
                return;
            }
            var feed = JSON.parse(feedProp.getValue().toString());
            var plan = feed && feed.UseCarBookPlan;
            var start = plan && plan.ChrgBookStart_HourMin;
            var weekdays = plan && plan.ChrgBookStart_Weekday;
            if (!start || !Array.isArray(weekdays)) {
                return;
            }

            var planDayIdx = weekdays.indexOf(1);
            if (planDayIdx < 0) {
                return;
            }

            var CalendarCls = Java.use("java.util.Calendar");
            var cal = CalendarCls.getInstance();
            // Calendar.DAY_OF_WEEK (7): Sun=1..Sat=7 -> Mon=0..Sun=6
            var nowDayIdx = (cal.get(7) + 5) % 7;
            // Calendar.HOUR_OF_DAY (11), Calendar.MINUTE (12)
            var nowMin = cal.get(11) * 60 + cal.get(12);
            var startMin = start.TimeInfoHour * 60 + start.TimeInfoMinute;

            var isStartInFuture = (planDayIdx !== nowDayIdx) || (nowMin < startMin - 2);
            if (!isStartInFuture) {
                return;
            }

            var weekdaysBool = [];
            for (var j = 0; j < activeEntry.UseCarBookWeekday.length; j++) {
                weekdaysBool.push(activeEntry.UseCarBookWeekday[j] === 1);
            }

            var payloadObj = {
                BookACOnOffSet: activeEntry.BookACSettSts === 2,
                BookBattHeartOnOffSet: activeEntry.BookBattHeartSetSts === 2,
                BookChargeOnOffSet: activeEntry.BookChargeSetSts === 2,
                OffPeakChargeFinishTimeSet: activeEntry.OffPeakChargeFinishTime,
                OffPeakChargeStartTimeSet: activeEntry.OffPeakChargeStartTime,
                UseCarBookID: activeEntry.UseCarBookID,
                UseCarBookMainSwtSet: activeEntry.UseCarBookSet === 2,
                UseCarBookTimeSet: activeEntry.UseCarBookTime,
                UseCarBookWeekdaySet: weekdaysBool
            };
            var payload = JSON.stringify(payloadObj);

            var CarPropertyValue = Java.use("mega.car.hardware.CarPropertyValue");
            var propVal = CarPropertyValue.$new.overload("int", "java.lang.Object").call(
                CarPropertyValue,
                83886150,
                StringCls.$new(payload)
            );
            MCP.setRawProp(propVal);

            lastRearmTs = nowMs;
            rearmAttemptsForSession++;
            voyahLog("info", "auto-rearm",
                "[+] [AUTO-REARM] Re-sent EnergyInfo/UseCarBook/Set (ID=" +
                activeEntry.UseCarBookID + ", trigger=" + triggerSource +
                ", attempt=" + rearmAttemptsForSession +
                ", planDay=" + planDayIdx + ", startMin=" + startMin +
                ", nowDay=" + nowDayIdx + ", nowMin=" + nowMin + ")"
            );
        } catch (err) {
            voyahLog("error", "auto-rearm", "[-] [AUTO-REARM] Error in maybeRearmBookingCharge(" + triggerSource + "): " + err);
        }
    };

    if (AUTO_REARM_ENABLED) {
    try {
        var ChargeSettings = Java.use("com.voyah.platform.carproperty.api.ChargeSettings");

        ChargeSettings.chargeEnable.overload("int").implementation = function (arg) {
            try {
                if (arg === 1) {
                    manualChargeOverride = true;
                    console.log("[*] [AUTO-REARM] Manual chargeEnable(1) detected; suppressing auto-rearm for session");
                }
            } catch (err) {}
            return this.chargeEnable(arg);
        };

        ChargeSettings.chargeImmediately.overload("int").implementation = function (arg) {
            try {
                if (arg === 2) {
                    manualChargeOverride = true;
                    console.log("[*] [AUTO-REARM] Manual chargeImmediately(2) detected; suppressing auto-rearm for session");
                }
            } catch (err) {}
            return this.chargeImmediately(arg);
        };

        ChargeSettings.onChangeEvent.overload("mega.car.hardware.CarPropertyValue").implementation = function (val) {
            this.onChangeEvent(val);
            try {
                if (val != null && val.getPropertyId() === 83886151) {
                    var rawVal = val.getValue();
                    if (rawVal != null) {
                        var state = parseInt(rawVal.toString(), 10);
                        if (state === 0) {
                            setTimeout(function () {
                                Java.perform(function () {
                                    maybeRearmBookingCharge("onChangeEvent");
                                });
                            }, 1500);
                        } else {
                            manualChargeOverride = false;
                            rearmAttemptsForSession = 0;
                        }
                    }
                }
            } catch (err) {
                console.error("[-] [AUTO-REARM] Error in ChargeSettings.onChangeEvent: " + err);
            }
        };

        setTimeout(function () {
            Java.perform(function () {
                maybeRearmBookingCharge("startup");
            });
        }, 2000);

        voyahLog("info", "auto-rearm", "[+] [AUTO-REARM] Background booking charge sync hooks registered");
    } catch (e) {
        voyahLog("error", "auto-rearm", "[-] Failed to hook ChargeSettings for auto-rearm: " + e);
    }
    } else {
        voyahLog("info", "auto-rearm", "[*] [AUTO-REARM] Disabled via config (params.autoRearm=false)");
    }

    // =========================================================================
    // 7. LIVE SCAN & REFRESH ACTIVE INSTANCES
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
