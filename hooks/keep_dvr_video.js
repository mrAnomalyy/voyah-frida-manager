// hooks/keep_dvr_video.js
// VOYAH H53 (monza) — MonzaDVR ("Запись вождения") Keep Video & Fast USB Copy Hook
// Target: com.mega.dvr (/system/priv-app/MonzaDVR/MonzaDVR.apk, version 1.0.20251128184302)
//
// Features:
//   1. "Оставить" button in DVRVideoListFragment multi-select bar (next to "На USB", works without USB):
//      Copies selected driving recordings from /camera/dvr/ to /camera/crash/EVT<timestamp>_sav.mp4,
//      copies/generates thumbnails in /camera/media/dvrThumb/, and inserts into MediaStore INTERNAL_CONTENT_URI
//      so they immediately appear in "Запись столкновения" for later playback or OEM "На USB" export.
//   2. "Оставить текущий" button in DVRVideoListFragment normal mode (next to "Выбрать"):
//      Cleanly finalizes the currently recording .hdvr-00.mp4 segment via DvrRecordManager.sendMsg(40)
//      (so the auto-record state machine immediately starts the next segment) and saves the finalized
//      segment into /camera/crash/ without waiting up to 3 minutes.
//   3. Progress dialog (SimpleDialog + copy_to_usb_layout) with "Фоновая передача" & "Отмена" for
//      both 1 and multiple files, plus tile copying-state indicator.
//   4. Fast 1 MB direct-ByteBuffer copy engine replacing the stock 4 KB loop in CopyMediaManager$CopyTask
//      for much faster OEM "На USB" transfers over Android 11 FUSE.
//
// Safety & Crash Guards:
//   - Fail-Safe Killswitch: aborts immediately if /data/local/tmp/voyah_safe_mode exists
//   - Strict try/catch boundaries around every hook, UI callback, and background worker
//   - Idempotent UI attachment (safe across re-injections and already-created fragments)

'use strict';

Java.perform(function () {
    console.log("[*] ================================================================");
    console.log("[*] VOYAH H53: Initializing MonzaDVR Keep-Video & Fast-Copy Hook...");
    console.log("[*] ================================================================");

    // =========================================================================
    // FAIL-SAFE KILLSWITCH (Zero Bootloop & Safe-Mode Protection)
    // =========================================================================
    try {
        var SafeFileCls = Java.use("java.io.File");
        if (SafeFileCls.$new("/data/local/tmp/voyah_safe_mode").exists()) {
            console.warn("[!] SAFE MODE ACTIVE (/data/local/tmp/voyah_safe_mode found).");
            console.warn("[!] Aborting all hooks immediately to protect vehicle stability.");
            return;
        }
    } catch (safeErr) {
        console.error("[-] Error checking safe mode: " + safeErr);
    }

    // =========================================================================
    // CORE JAVA CLASSES & CONSTANTS
    // =========================================================================
    var PKG = "com.mega.dvr";
    var CRASH_DIR = "/camera/crash/";
    var THUMB_DIR = "/camera/media/dvrThumb/";
    var MIN_CRASH_RESERVE_BYTES = 550 * 1024 * 1024; // Leave >= 550 MB free (stock warning starts < 500 MB)
    var COPY_BUFFER_BYTES = 1048576; // 1 MB direct ByteBuffer

    var JavaString = Java.use("java.lang.String");
    var JavaLong = Java.use("java.lang.Long");
    var FileCls = Java.use("java.io.File");
    var FileInputStream = Java.use("java.io.FileInputStream");
    var FileOutputStream = Java.use("java.io.FileOutputStream");
    var FileChannelCls = Java.use("java.nio.channels.FileChannel");
    var ByteBuffer = Java.use("java.nio.ByteBuffer");
    var Handler = Java.use("android.os.Handler");
    var Looper = Java.use("android.os.Looper");
    var StatFs = Java.use("android.os.StatFs");
    var View = Java.use("android.view.View");
    var ViewGroupLayoutParams = Java.use("android.view.ViewGroup$LayoutParams");
    var Button = Java.use("android.widget.Button");
    var TextView = Java.use("android.widget.TextView");
    var ProgressBar = Java.use("android.widget.ProgressBar");
    var Toast = Java.use("android.widget.Toast");
    var LayoutInflater = Java.use("android.view.LayoutInflater");
    var ContentResolverCls = Java.use("android.content.ContentResolver");
    var ColorStateList = Java.use("android.content.res.ColorStateList");
    var ConstraintLayout = Java.use("androidx.constraintlayout.widget.ConstraintLayout");
    var ConstraintLayoutLP = Java.use("androidx.constraintlayout.widget.ConstraintLayout$LayoutParams");
    var Executors = Java.use("java.util.concurrent.Executors");
    var ExecutorCls = Java.use("java.util.concurrent.Executor");
    var ContentValues = Java.use("android.content.ContentValues");
    var MediaStoreVideo = Java.use("android.provider.MediaStore$Video$Media");
    var MediaMetadataRetriever = Java.use("android.media.MediaMetadataRetriever");
    var SimpleDateFormat = Java.use("java.text.SimpleDateFormat");
    var Locale = Java.use("java.util.Locale");
    var DateCls = Java.use("java.util.Date");
    var SystemCls = Java.use("java.lang.System");
    var ArrayList = Java.use("java.util.ArrayList");

    var DvrApplication = Java.use("com.mega.dvr.base.DvrApplication");
    var OptionEnum = Java.use("com.mega.dvr.base.Constants$OptionEnum");
    var BaseVideoListFragment = Java.use("com.mega.dvr.ui.BaseVideoListFragment");
    var BaseVideoListViewModel = Java.use("com.mega.dvr.ui.BaseVideoListViewModel");
    var LifecycleObserver = Java.use("androidx.lifecycle.Observer");
    var MediaBeanCls = Java.use("com.mega.dvr.bean.MediaBean");
    var SimpleDialogBuilder = Java.use("com.mega.dvr.dialog.SimpleDialog$Builder");
    var DialogOnClickListener = Java.use("android.content.DialogInterface$OnClickListener");
    var ViewOnClickListener = Java.use("android.view.View$OnClickListener");
    var RunnableCls = Java.use("java.lang.Runnable");
    var MediaUtil = Java.use("com.mega.dvr.util.MediaUtil");
    var DvrRecordManager = Java.use("com.mega.dvr.record.DvrRecordManager");
    var MonzaRecordManager = Java.use("com.mega.dvr.record.MonzaRecordManager");
    var SettingPreference = Java.use("com.mega.dvr.setting.SettingPreference");
    var DvrMainActivity = Java.use("com.mega.dvr.activity.DvrMainActivity");
    var CopyTaskCls = Java.use("com.mega.dvr.util.CopyMediaManager$CopyTask");
    var CarDvrCbCls = Java.use("com.mega.dvr.record.DvrRecordManager$CarDvrStatusChangedCallback");

    var mainHandler = Handler.$new(Looper.getMainLooper());
    var copyExecutor = Java.cast(Executors.newSingleThreadExecutor(), ExecutorCls);
    var resCache = {};
    var fragmentStates = {}; // identityHashCode(fragment) -> state
    var activeKeepCurrent = false;
    var LOAD_TAG = Math.floor(Math.random() * 1000000000);

    // Reusable callback dispatch table (retained until Java unregisters/finishes)
    var nextSlotId = 1;
    var runnableSlots = {};
    var runnableRefs = {};
    var viewClickSlots = {};
    var recordFinishSlots = {};
    var recordCbRefs = {};
    var liveObserverSlots = {};
    var activeDlgState = null;

    var ReusableObserver = Java.registerClass({
        name: "com.mega.dvr.hook.KeepObserver_" + LOAD_TAG,
        implements: [LifecycleObserver],
        fields: { slotId: "int" },
        methods: {
            onChanged: function (obj) {
                var self = this;
                var retainedObj = obj ? Java.retain(obj) : null;
                Java.perform(function () {
                    try {
                        var fn = liveObserverSlots[self.slotId.value];
                        if (fn) fn(retainedObj);
                    } catch (e) {
                        console.error("[-] ReusableObserver error: " + e);
                    }
                });
            }
        }
    });

    var ReusableRunnable = Java.registerClass({
        name: "com.mega.dvr.hook.KeepRunnable_" + LOAD_TAG,
        implements: [RunnableCls],
        fields: { slotId: "int" },
        methods: {
            run: function () {
                var self = this;
                Java.perform(function () {
                    var id = -1;
                    try {
                        id = self.slotId.value;
                        var fn = runnableSlots[id];
                        if (fn) fn();
                    } catch (e) {
                        console.error("[-] ReusableRunnable error: " + e);
                    } finally {
                        if (id >= 0) {
                            delete runnableSlots[id];
                            delete runnableRefs[id];
                        }
                    }
                });
            }
        }
    });

    var ReusableViewClick = Java.registerClass({
        name: "com.mega.dvr.hook.KeepViewClick_" + LOAD_TAG,
        implements: [ViewOnClickListener],
        fields: { slotId: "int" },
        methods: {
            onClick: function (v) {
                var self = this;
                var retainedV = v ? Java.retain(v) : null;
                Java.perform(function () {
                    try {
                        var fn = viewClickSlots[self.slotId.value];
                        if (fn) fn(retainedV);
                    } catch (e) {
                        console.error("[-] ReusableViewClick error: " + e);
                    }
                });
            }
        }
    });

    var ReusableDlgClick = Java.registerClass({
        name: "com.mega.dvr.hook.KeepDlgClick_" + LOAD_TAG,
        implements: [DialogOnClickListener],
        fields: { whichBtn: "int" },
        methods: {
            onClick: function (dlg, which) {
                var self = this;
                Java.perform(function () {
                    try {
                        var st = activeDlgState;
                        if (st) {
                            if (self.whichBtn.value === -2 && st.cancelFlag) {
                                st.cancelFlag.cancelled = true;
                            }
                            if (st.fragment && st.dialog) {
                                try { st.fragment.mDialogCache.value.remove(st.dialog); } catch (ce) {}
                            }
                        }
                        if (dlg) {
                            try { dlg.dismiss(); } catch (de) {}
                        }
                    } catch (e) {
                        console.error("[-] ReusableDlgClick error: " + e);
                    }
                });
            }
        }
    });

    // Permanent singleton dialog button listeners (never GC'd while script is loaded)
    var dlgPosListener = Java.retain(ReusableDlgClick.$new());
    dlgPosListener.whichBtn.value = -1;
    var dlgNegListener = Java.retain(ReusableDlgClick.$new());
    dlgNegListener.whichBtn.value = -2;

    var ReusableRecordCb = Java.registerClass({
        name: "com.mega.dvr.hook.KeepRecordCb_" + LOAD_TAG,
        implements: [CarDvrCbCls],
        fields: { slotId: "int" },
        methods: {
            onCamStatusChanged: function (status) {},
            onStatusChanged: function (status) {},
            onRecordFinish: function (recordInfo) {
                var self = this;
                var retainedInfo = recordInfo ? Java.retain(recordInfo) : null;
                Java.perform(function () {
                    try {
                        var fn = recordFinishSlots[self.slotId.value];
                        if (fn) fn(retainedInfo);
                    } catch (e) {
                        console.error("[-] ReusableRecordCb error: " + e);
                    }
                });
            }
        }
    });

    // =========================================================================
    // HELPERS
    // =========================================================================
    function makeRunnable(fn) {
        var id = nextSlotId++;
        runnableSlots[id] = fn;
        var r = Java.retain(ReusableRunnable.$new());
        r.slotId.value = id;
        runnableRefs[id] = r;
        return r;
    }

    function cancelDelayedRunnable(r) {
        try {
            if (!r) return;
            mainHandler.removeCallbacks(r);
            var id = r.slotId.value;
            delete runnableSlots[id];
            delete runnableRefs[id];
        } catch (e) {}
    }

    function postMain(fn) {
        try {
            mainHandler.post(makeRunnable(fn));
        } catch (e) {
            console.error("[-] postMain error: " + e);
        }
    }

    function postMainDelayed(fn, delayMs) {
        try {
            var r = makeRunnable(fn);
            mainHandler.postDelayed(r, delayMs);
            return r;
        } catch (e) {
            console.error("[-] postMainDelayed error: " + e);
            return null;
        }
    }

    function runBackground(fn) {
        try {
            copyExecutor.execute(makeRunnable(fn));
        } catch (e) {
            console.error("[-] runBackground error: " + e);
        }
    }

    function makeViewClick(fn) {
        var id = nextSlotId++;
        viewClickSlots[id] = fn;
        var l = Java.retain(ReusableViewClick.$new());
        l.slotId.value = id;
        return l;
    }

    function makeObserver(fn) {
        var id = nextSlotId++;
        liveObserverSlots[id] = fn;
        var o = Java.retain(ReusableObserver.$new());
        o.slotId.value = id;
        return o;
    }

    function resId(ctx, name, defType) {
        var key = defType + ":" + name;
        if (resCache[key] !== undefined) {
            return resCache[key];
        }
        var id = ctx.getResources().getIdentifier(name, defType, PKG);
        resCache[key] = id;
        return id;
    }

    function dpToPx(ctx, dp) {
        var density = ctx.getResources().getDisplayMetrics().density.value;
        return Math.round(dp * density);
    }

    function showToast(ctx, text, duration) {
        var rCtx = ctx ? Java.retain(ctx) : null;
        postMain(function () {
            try {
                var appCtx = DvrApplication.getInstance();
                var toastCtx = rCtx ? rCtx : appCtx;
                try {
                    if (rCtx) {
                        var disp = rCtx.getDisplay();
                        if (disp) {
                            toastCtx = appCtx.createDisplayContext(disp);
                        }
                    }
                } catch (dispErr) {
                    toastCtx = rCtx ? rCtx : appCtx;
                }
                var layoutId = resId(toastCtx, "layout_toast", "layout");
                var contentId = resId(toastCtx, "toast_content", "id");
                if (layoutId > 0 && contentId > 0) {
                    var toast = Toast.$new(toastCtx);
                    var inflater = Java.cast(LayoutInflater.from(toastCtx), LayoutInflater);
                    var view = inflater.inflate(layoutId, null);
                    var tv = Java.cast(view.findViewById(contentId), TextView);
                    tv.setLayoutParams(ViewGroupLayoutParams.$new(590, 100));
                    tv.setText(JavaString.$new(text));
                    toast.setGravity(81, 0, 400);
                    toast.setDuration(duration || 0);
                    toast.setView(view);
                    toast.show();
                } else {
                    Toast.makeText(toastCtx, JavaString.$new(text), duration || 0).show();
                }
            } catch (e) {
                console.error("[-] showToast error: " + e);
            }
        });
    }

    function extractTimestamp17(fileNameOrTitle, fallbackMs) {
        try {
            if (fileNameOrTitle) {
                var m = String(fileNameOrTitle).match(/(\d{17})/);
                if (m && m[1]) {
                    return m[1];
                }
            }
        } catch (e) {}
        try {
            var sdf = SimpleDateFormat.$new("yyyyMMddHHmmssSSS", Locale.getDefault());
            return String(sdf.format(DateCls.$new(fallbackMs > 0 ? fallbackMs : Date.now())));
        } catch (e2) {
            return String(Date.now()) + "0000";
        }
    }

    function fastCopyFile(srcPath, dstWritePath, finalRenamePath, onBytesDelta, isCancelledFn) {
        var fis = null;
        var fos = null;
        var inCh = null;
        var outCh = null;
        var ok = false;
        try {
            var srcFile = FileCls.$new(srcPath);
            if (!srcFile.exists()) {
                console.error("[-] fastCopyFile source missing: " + srcPath);
                return false;
            }
            fis = FileInputStream.$new(srcFile);
            fos = FileOutputStream.$new(dstWritePath);
            inCh = Java.cast(fis.getChannel(), FileChannelCls);
            outCh = Java.cast(fos.getChannel(), FileChannelCls);

            var cancelled = false;
            var buf = ByteBuffer.allocateDirect(COPY_BUFFER_BYTES);
            while (inCh.read(buf) !== -1) {
                if (isCancelledFn && isCancelledFn()) {
                    cancelled = true;
                    break;
                }
                buf.flip();
                while (buf.hasRemaining()) {
                    var written = outCh.write(buf);
                    if (written > 0 && onBytesDelta) {
                        onBytesDelta(written);
                    }
                }
                buf.clear();
            }
            if (!cancelled) {
                fos.getFD().sync();
                ok = true;
            }
        } catch (e) {
            console.error("[-] fastCopyFile error (" + srcPath + " -> " + dstWritePath + "): " + e);
            ok = false;
        } finally {
            try { if (inCh) inCh.close(); } catch (e1) {}
            try { if (outCh) outCh.close(); } catch (e2) {}
            try { if (fis) fis.close(); } catch (e3) {}
            try { if (fos) fos.close(); } catch (e4) {}
        }

        if (!ok) {
            try {
                var incomplete = FileCls.$new(dstWritePath);
                if (incomplete.exists()) {
                    incomplete.delete();
                }
            } catch (delErr) {}
            return false;
        }

        if (finalRenamePath && finalRenamePath !== dstWritePath) {
            try {
                var tmpF = FileCls.$new(dstWritePath);
                var dstF = FileCls.$new(finalRenamePath);
                if (!tmpF.renameTo(dstF)) {
                    console.error("[-] renameTo failed: " + dstWritePath + " -> " + finalRenamePath);
                    return false;
                }
                dstF.setReadable(true, false);
            } catch (renErr) {
                console.error("[-] renameTo exception: " + renErr);
                return false;
            }
        }
        return true;
    }

    function copyOrGenerateThumbnail(oldTitle, dstPath, newTitle) {
        try {
            var thumbDir = FileCls.$new(THUMB_DIR);
            if (!thumbDir.exists()) {
                thumbDir.mkdirs();
            }
            var dstThumb = FileCls.$new(THUMB_DIR + newTitle + ".png");
            if (!dstThumb.exists()) {
                var copied = false;
                if (oldTitle) {
                    var srcThumb = FileCls.$new(THUMB_DIR + oldTitle + ".png");
                    if (srcThumb.exists()) {
                        copied = fastCopyFile(srcThumb.getAbsolutePath(), dstThumb.getAbsolutePath(), null, null, null);
                        if (copied) {
                            dstThumb.setReadable(true, false);
                        }
                    }
                }
                if (!copied) {
                    MediaUtil.loadMediaThumbToPng(dstPath, null);
                }
            }
        } catch (e) {
            console.warn("[-] Thumbnail copy warning: " + e);
        }
    }

    function findExistingMediaStoreId(resolver, internalUri, dstPath) {
        var cursor = null;
        try {
            var proj = Java.array("java.lang.String", ["_id"]);
            var args = Java.array("java.lang.String", [dstPath]);
            cursor = resolver.query(internalUri, proj, JavaString.$new("_data = ?"), args, null);
            if (cursor != null && cursor.moveToFirst()) {
                return Number(cursor.getLong(0));
            }
        } catch (e) {
            console.warn("[-] findExistingMediaStoreId warning: " + e);
        } finally {
            try { if (cursor) cursor.close(); } catch (cErr) {}
        }
        return -1;
    }

    function registerInMediaStore(ctx, dstPath, mediaBean) {
        try {
            var resolver = Java.cast(ctx.getContentResolver(), ContentResolverCls);
            var internalUri = MediaStoreVideo.INTERNAL_CONTENT_URI.value;
            var dstFile = FileCls.$new(dstPath);
            if (!dstFile.exists()) {
                return;
            }

            var duration = 0;
            var createDate = 0;
            try {
                if (mediaBean) {
                    duration = Number(mediaBean.getDuration());
                    createDate = Number(mediaBean.getCreateDate());
                }
            } catch (e) {}

            if (duration <= 0) {
                try {
                    var mmr = MediaMetadataRetriever.$new();
                    mmr.setDataSource(dstPath);
                    var durStr = mmr.extractMetadata(9);
                    if (durStr) {
                        duration = parseInt(durStr, 10) || 0;
                    }
                    mmr.release();
                } catch (mmrErr) {
                    console.warn("[-] MediaMetadataRetriever duration fallback failed: " + mmrErr);
                }
            }
            if (duration <= 0) {
                duration = 15000;
            }
            if (createDate <= 0) {
                createDate = Number(dstFile.lastModified());
            }

            var nowMs = Date.now();
            var values = ContentValues.$new();
            values.put("_display_name", JavaString.$new(dstFile.getName()));
            values.put("_data", JavaString.$new(dstPath));
            values.put("datetaken", JavaLong.valueOf(createDate));
            values.put("date_added", JavaLong.valueOf(nowMs));
            values.put("date_modified", JavaLong.valueOf(Math.floor(createDate / 1000)));
            values.put("mime_type", JavaString.$new("video/mp4"));
            values.put("_size", JavaLong.valueOf(Number(dstFile.length())));
            values.put("duration", JavaLong.valueOf(duration));

            var existingId = findExistingMediaStoreId(resolver, internalUri, dstPath);
            if (existingId < 0) {
                var inserted = resolver.insert(internalUri, values);
                console.log("[+] MediaStore inserted: " + inserted + " (" + dstPath + ")");
            } else {
                var args = Java.array("java.lang.String", [String(existingId)]);
                resolver.update(internalUri, values, JavaString.$new("_id = ?"), args);
                console.log("[+] MediaStore updated id=" + existingId + " (" + dstPath + ")");
            }
        } catch (e) {
            console.error("[-] registerInMediaStore error: " + e);
        }
    }

    function buildMediaBeanForFile(filePath, durationHintMs) {
        var f = FileCls.$new(filePath);
        var name = String(f.getName());
        var title = name.replace(/\.mp4$/i, "");
        var size = Number(f.length());
        var dur = durationHintMs > 0 ? durationHintMs : 0;
        if (dur <= 0) {
            try {
                var mmr = MediaMetadataRetriever.$new();
                mmr.setDataSource(filePath);
                var durStr = mmr.extractMetadata(9);
                if (durStr) {
                    dur = parseInt(durStr, 10) || 0;
                }
                mmr.release();
            } catch (e) {}
        }
        var bean = MediaBeanCls.$new();
        bean.setId(Date.now());
        bean.setTitle(JavaString.$new(title));
        bean.setFileName(JavaString.$new(name));
        bean.setOriginalPath(JavaString.$new(filePath));
        bean.setFileSize(size);
        bean.setDuration(dur);
        bean.setCreateDate(Number(f.lastModified()));
        return bean;
    }

    // =========================================================================
    // 1. FAST 1 MB COPY ENGINE FOR OEM "НА USB" (CopyMediaManager$CopyTask)
    // =========================================================================
    try {
        CopyTaskCls.doInBackground.overload("[Ljava.util.List;").implementation = function (lists) {
            try {
                var arrayList = ArrayList.$new();
                var totalSize = 0;
                for (var i = 0; i < lists.length; i++) {
                    var sub = lists[i];
                    if (sub == null) continue;
                    var it = sub.iterator();
                    while (it.hasNext()) {
                        var mb = Java.cast(it.next(), MediaBeanCls);
                        totalSize += Number(mb.getFileSize());
                    }
                    arrayList.addAll(sub);
                }
                if (totalSize <= 0) {
                    totalSize = 1;
                }

                var volumePath = String(this.mVolumePath.value);
                var handler = this.mHandler.value;
                var selfTask = this;
                var copiedCount = 0;
                var transferSize = 0;
                var lastPct = -1;
                var lastMsgMs = 0;
                var sep = String(FileCls.separator.value);

                console.log("[+] [FAST-USB] Starting fast 1MB copy for " + arrayList.size() + " file(s), total=" + totalSize);

                for (var idx = 0; idx < arrayList.size(); idx++) {
                    if (selfTask.isCancelled()) {
                        break;
                    }
                    var item = Java.cast(arrayList.get(idx), MediaBeanCls);
                    var srcPath = String(item.getOriginalPath());
                    var fName = item.getFileName();
                    var fNameStr = fName ? String(fName) : "";
                    if (!fNameStr) {
                        fNameStr = String(FileCls.$new(srcPath).getName());
                    }
                    var outPath = volumePath + sep + fNameStr;
                    this.mOutFilePath.value = JavaString.$new(outPath);

                    var ok = fastCopyFile(
                        srcPath,
                        outPath,
                        null,
                        function (delta) {
                            transferSize += delta;
                            selfTask.mTransferSize.value = transferSize;
                            var pct = Math.min(100, Math.floor((transferSize * 100) / totalSize));
                            var now = Date.now();
                            if (handler && pct !== lastPct && (now - lastMsgMs >= 100 || pct === 100)) {
                                lastPct = pct;
                                lastMsgMs = now;
                                handler.sendMessage(handler.obtainMessage(4096, pct, 0));
                            }
                        },
                        function () {
                            return selfTask.isCancelled();
                        }
                    );

                    if (ok) {
                        copiedCount++;
                        this.mCopiedCount.value = copiedCount;
                        if (handler) {
                            handler.sendMessage(handler.obtainMessage(4097, JavaLong.valueOf(Number(item.getId()))));
                        }
                    } else if (selfTask.isCancelled()) {
                        break;
                    }
                }

                var listener = this.mListener.value;
                if (listener != null && handler != null) {
                    var rListener = Java.retain(listener);
                    var allDone = (copiedCount === arrayList.size());
                    handler.post(makeRunnable(function () {
                        rListener.copyResult(allDone);
                    }));
                }
                return null;
            } catch (fastErr) {
                console.warn("[-] [FAST-USB] Falling back to OEM doInBackground: " + fastErr);
                return this.doInBackground(lists);
            }
        };
        console.log("[+] [FAST-USB] CopyMediaManager$CopyTask.doInBackground hooked (1 MB buffer)");
    } catch (e) {
        console.warn("[-] Failed to hook CopyMediaManager$CopyTask: " + e);
    }

    // =========================================================================
    // 2. KEEP MEDIA FLOW (Shared by "Оставить" and "Оставить текущий")
    // =========================================================================
    function startKeepMediaTask(fragment, mediaBeans, isFromSelectionMode) {
        try {
            var rFragment = Java.retain(fragment);
            var rawCtx = rFragment.getContext();
            var appCtx = Java.retain(DvrApplication.getInstance());
            var ctx = Java.retain(rawCtx ? rawCtx : appCtx);
            if (!mediaBeans || mediaBeans.length === 0) {
                showToast(ctx, "Нет выбранных видео", 0);
                return;
            }

            var crashDirFile = FileCls.$new(CRASH_DIR);
            if (!crashDirFile.exists()) {
                crashDirFile.mkdirs();
            }

            var toCopy = [];
            var skippedCount = 0;
            var totalBytes = 0;
            for (var i = 0; i < mediaBeans.length; i++) {
                var mb = Java.retain(mediaBeans[i]);
                var origPath = String(mb.getOriginalPath());
                var origTitle = mb.getTitle() ? String(mb.getTitle()) : String(FileCls.$new(origPath).getName()).replace(/\.mp4$/i, "");
                var createDate = Number(mb.getCreateDate());
                var ts = extractTimestamp17(origTitle, createDate);
                var newTitle = "EVT" + ts + "_sav";
                var dstPath = CRASH_DIR + newTitle + ".mp4";
                var dstFile = FileCls.$new(dstPath);
                var srcSize = Number(mb.getFileSize());
                if (srcSize <= 0) {
                    srcSize = Number(FileCls.$new(origPath).length());
                }

                if (dstFile.exists() && Number(dstFile.length()) > 0 && Number(dstFile.length()) === srcSize) {
                    skippedCount++;
                    continue;
                }
                toCopy.push({
                    bean: mb,
                    srcPath: origPath,
                    oldTitle: origTitle,
                    newTitle: newTitle,
                    dstPath: dstPath,
                    tmpPath: dstPath + ".tmp",
                    size: srcSize
                });
                totalBytes += srcSize;
            }

            if (isFromSelectionMode) {
                try {
                    fragment.unSelectAll();
                    var vmReset = Java.cast(fragment.viewModel.value, BaseVideoListViewModel);
                    vmReset.optionState.value.setValue(OptionEnum.STATE_COMMON.value);
                    fragment.mDvrListAdapter.value.setSelectMode(false);
                } catch (uiResetErr) {
                    console.warn("[-] uiReset warning: " + uiResetErr);
                }
            }

            if (toCopy.length === 0) {
                showToast(ctx, "Выбранные видео уже сохранены (" + skippedCount + ")", 0);
                return;
            }

            var freeBytes = Number(StatFs.$new(CRASH_DIR).getAvailableBytes());
            if (freeBytes - totalBytes < MIN_CRASH_RESERVE_BYTES) {
                showToast(ctx, "Недостаточно места в Записи столкновения", 1);
                return;
            }

            // Build & show OEM progress dialog (shown for 1 or more files)
            var copyLayoutId = resId(ctx, "copy_to_usb_layout", "layout");
            var progressBarId = resId(ctx, "copy_progress_bar", "id");
            var bgStrId = resId(ctx, "transfer_btn_background", "string");
            var cancelStrId = resId(ctx, "cancel", "string");

            var inflater = Java.cast(LayoutInflater.from(ctx), LayoutInflater);
            var viewInflate = inflater.inflate(copyLayoutId, null);
            var progressBar = Java.retain(Java.cast(viewInflate.findViewById(progressBarId), ProgressBar));
            progressBar.setMax(100);
            progressBar.setProgress(0);

            var cancelFlag = { cancelled: false };
            var dialogHolder = { dialog: null };

            var builder = SimpleDialogBuilder.$new(ctx);
            builder.setTitle.overload("java.lang.CharSequence").call(builder, JavaString.$new("Сохранение в Запись столкновения"));
            builder.setContentView(viewInflate);
            builder.setCanceledOnTouchOutside(false);
            builder.setPositive(bgStrId, dlgPosListener);
            builder.setNegative(cancelStrId, dlgNegListener);
            var progressDialog = Java.retain(builder.create());
            dialogHolder.dialog = progressDialog;
            activeDlgState = {
                cancelFlag: cancelFlag,
                dialog: progressDialog,
                fragment: rFragment
            };
            try { rFragment.mDialogCache.value.add(progressDialog); } catch (cacheErr) {}
            progressDialog.show();

            var javaMediaList = Java.retain(ArrayList.$new());
            for (var j = 0; j < toCopy.length; j++) {
                javaMediaList.add(toCopy[j].bean);
            }
            try {
                rFragment.updateMediaCopyStatus(javaMediaList, true);
            } catch (markErr) {}

            runBackground(function () {
                var copiedBytes = 0;
                var lastPct = -1;
                var lastPostMs = 0;
                var savedOk = 0;
                var failed = 0;
                if (totalBytes <= 0) totalBytes = 1;

                for (var k = 0; k < toCopy.length; k++) {
                    if (cancelFlag.cancelled) break;
                    var job = toCopy[k];
                    var ok = fastCopyFile(
                        job.srcPath,
                        job.tmpPath,
                        job.dstPath,
                        function (delta) {
                            copiedBytes += delta;
                            var pct = Math.min(100, Math.floor((copiedBytes * 100) / totalBytes));
                            var now = Date.now();
                            if (pct !== lastPct && (now - lastPostMs >= 80 || pct === 100)) {
                                lastPct = pct;
                                lastPostMs = now;
                                postMain(function () {
                                    try {
                                        if (progressBar) progressBar.setProgress(pct);
                                    } catch (e) {}
                                });
                            }
                        },
                        function () {
                            return cancelFlag.cancelled;
                        }
                    );

                    if (ok) {
                        copyOrGenerateThumbnail(job.oldTitle, job.dstPath, job.newTitle);
                        registerInMediaStore(appCtx, job.dstPath, job.bean);
                        savedOk++;
                    } else if (!cancelFlag.cancelled) {
                        failed++;
                    }
                }

                if (savedOk > 0) {
                    try {
                        Java.cast(appCtx.getContentResolver(), ContentResolverCls).notifyChange(MediaStoreVideo.INTERNAL_CONTENT_URI.value, null);
                    } catch (notifyErr) {}
                }

                postMain(function () {
                    try {
                        if (dialogHolder.dialog && dialogHolder.dialog.isShowing()) {
                            dialogHolder.dialog.dismiss();
                        }
                    } catch (dErr) {}
                    try {
                        if (dialogHolder.dialog) {
                            rFragment.mDialogCache.value.remove(dialogHolder.dialog);
                        }
                    } catch (cErr) {}
                    if (activeDlgState && activeDlgState.dialog === dialogHolder.dialog) {
                        activeDlgState = null;
                    }
                    try {
                        rFragment.updateMediaCopyStatus(javaMediaList, false);
                    } catch (uErr) {}

                    if (cancelFlag.cancelled) {
                        showToast(ctx, "Сохранение отменено (сохранено: " + savedOk + ")", 0);
                    } else if (failed > 0 && savedOk === 0) {
                        showToast(ctx, "Ошибка сохранения видео", 1);
                    } else if (skippedCount > 0) {
                        showToast(ctx, "Сохранено: " + savedOk + ", пропущено дублей: " + skippedCount, 1);
                    } else {
                        showToast(ctx, "Сохранено в Запись столкновения: " + savedOk, 1);
                    }
                });
            });
        } catch (err) {
            console.error("[-] startKeepMediaTask error: " + err);
        }
    }

    // =========================================================================
    // 3. KEEP CURRENT RECORDING FLOW ("Оставить текущий")
    // =========================================================================
    function handleKeepCurrentClick(fragment, btnKeepCurrent) {
        try {
            var rFragment = Java.retain(fragment);
            var rBtnKeepCurr = Java.retain(btnKeepCurrent);
            var rawCtx = rFragment.getContext();
            var ctx = Java.retain(rawCtx ? rawCtx : DvrApplication.getInstance());
            if (activeKeepCurrent) {
                showToast(ctx, "Уже выполняется сохранение текущего видео…", 0);
                return;
            }

            var recMgr = Java.retain(DvrRecordManager.getInstance());
            var isRec = recMgr.isRecordingState();
            var recType = MonzaRecordManager.getInstance().currentRecordingType();
            var isPrep = recMgr.isPreparing();

            if (!isRec || recType !== 2 || isPrep) {
                showToast(ctx, "Сейчас нет активной обычной записи", 0);
                return;
            }

            activeKeepCurrent = true;
            rBtnKeepCurr.setEnabled(false);
            rBtnKeepCurr.setText(JavaString.$new("Сохранение…"));
            showToast(ctx, "Финализация текущего ролика…", 0);

            var handled = false;
            var cbSlotId = nextSlotId++;
            var cbInstance = Java.retain(ReusableRecordCb.$new());
            cbInstance.slotId.value = cbSlotId;
            recordCbRefs[cbSlotId] = cbInstance;
            var timeoutRunnable = null;

            function resetKeepCurrentUi() {
                activeKeepCurrent = false;
                postMain(function () {
                    try {
                        rBtnKeepCurr.setEnabled(true);
                        rBtnKeepCurr.setText(JavaString.$new("Оставить текущий"));
                    } catch (e) {}
                });
            }

            function cleanupCallback() {
                delete recordFinishSlots[cbSlotId];
                postMain(function () {
                    try { recMgr.unRegisterCallback(cbInstance); } catch (e) {}
                    delete recordCbRefs[cbSlotId];
                });
            }

            recordFinishSlots[cbSlotId] = function (recordInfo) {
                if (handled) return;
                handled = true;
                cleanupCallback();
                cancelDelayedRunnable(timeoutRunnable);

                var filePath = "";
                var dur = 0;
                try {
                    if (recordInfo) {
                        filePath = String(recordInfo.getFileName());
                        dur = Number(recordInfo.getDuration());
                    }
                } catch (e3) {}

                console.log("[+] [KEEP-CURRENT] onRecordFinish: " + filePath + " dur=" + dur);
                resetKeepCurrentUi();

                try {
                    if (!SettingPreference.getAutoRecord()) {
                        postMainDelayed(function () {
                            try {
                                if (!MonzaRecordManager.getInstance().isRecordingState()) {
                                    MonzaRecordManager.getInstance().startRecord(2);
                                }
                            } catch (e) {}
                        }, 500);
                    }
                } catch (autoErr) {}

                if (!filePath || !FileCls.$new(filePath).exists()) {
                    showToast(ctx, "Не удалось получить текущий файл записи", 1);
                    return;
                }

                var bean = Java.retain(buildMediaBeanForFile(filePath, 0));
                postMain(function () {
                    startKeepMediaTask(rFragment, [bean], false);
                });
            };

            timeoutRunnable = postMainDelayed(function () {
                if (handled) return;
                handled = true;
                cleanupCallback();
                resetKeepCurrentUi();
                showToast(ctx, "Таймаут финализации записи", 1);
            }, 12000);

            recMgr.registerCallback(cbInstance);
            // MSG_NORMAL_STOP_RECORD = 40 (identical to the 3-minute segment timer)
            recMgr.sendMsg(40);
        } catch (err) {
            activeKeepCurrent = false;
            try {
                btnKeepCurrent.setEnabled(true);
                btnKeepCurrent.setText(JavaString.$new("Оставить текущий"));
            } catch (e2) {}
            console.error("[-] handleKeepCurrentClick error: " + err);
        }
    }

    // =========================================================================
    // 4. UI ATTACHMENT FOR DVRVideoListFragment (getType() == 1)
    // =========================================================================
    function applyKeepCurrentLayout(ctx, btnKeepCurrent, btnSelect, selectVisible) {
        var selLp = Java.cast(btnSelect.getLayoutParams(), ConstraintLayoutLP);
        if (selectVisible) {
            selLp.setMarginEnd(dpToPx(ctx, 430));
        } else {
            selLp.setMarginEnd(dpToPx(ctx, 140));
        }
        btnSelect.setLayoutParams(selLp);

        var keepCurrLp = Java.cast(btnKeepCurrent.getLayoutParams(), ConstraintLayoutLP);
        keepCurrLp.bottomToBottom.value = 0;
        keepCurrLp.bottomMargin.value = dpToPx(ctx, 30);
        if (selectVisible) {
            keepCurrLp.startToEnd.value = btnSelect.getId();
            keepCurrLp.startToStart.value = -1;
            keepCurrLp.endToEnd.value = -1;
            keepCurrLp.setMarginStart(dpToPx(ctx, 20));
            keepCurrLp.setMarginEnd(0);
        } else {
            keepCurrLp.startToEnd.value = -1;
            keepCurrLp.startToStart.value = 0;
            keepCurrLp.endToEnd.value = 0;
            keepCurrLp.setMarginStart(0);
            keepCurrLp.setMarginEnd(dpToPx(ctx, 140));
        }
        btnKeepCurrent.setLayoutParams(keepCurrLp);
    }

    function syncUiState(fragment, state, explicitOptState) {
        if (!state) return;
        try {
            var optState = explicitOptState;
            if (!optState) {
                var vm = Java.cast(fragment.viewModel.value, BaseVideoListViewModel);
                optState = vm.optionState.value.getValue();
            }
            var isSelectMode = (optState != null && !optState.equals(OptionEnum.STATE_COMMON.value));
            var hasSelection = (optState != null && (optState.equals(OptionEnum.STATE_CHOSEN_SELECTED.value) || optState.equals(OptionEnum.STATE_CHOSEN_SELECT_ALL.value)));

            state.btnKeep.setVisibility(isSelectMode ? 0 : 8);
            state.btnKeep.setEnabled(hasSelection);
            state.btnKeepCurrent.setVisibility(isSelectMode ? 8 : 0);

            if (!isSelectMode && state.rootCl) {
                var selectVisible = (state.btnSelect.getVisibility() === 0);
                if (state.lastSelectVisible !== selectVisible) {
                    state.lastSelectVisible = selectVisible;
                    var ctx = fragment.getContext();
                    if (ctx) {
                        applyKeepCurrentLayout(ctx, state.btnKeepCurrent, state.btnSelect, selectVisible);
                    }
                }
            }
        } catch (e) {
            console.warn("[-] syncUiState error: " + e);
        }
    }

    function attachKeepButtons(fragment, view) {
        try {
            if (!fragment || !view) return;
            if (fragment.getType() !== 1) return; // Only "Видео вождения" (DVRVideoListFragment)

            var hash = SystemCls.identityHashCode(fragment);
            if (fragmentStates[hash] && fragmentStates[hash].rootView === view) {
                syncUiState(fragment, fragmentStates[hash]);
                return;
            }
            if (!ConstraintLayout.class.isInstance(view)) {
                console.warn("[-] Root view is not ConstraintLayout");
                return;
            }

            var ctx = fragment.getContext();
            if (!ctx) return;

            var rFragment = Java.retain(fragment);
            var rView = Java.retain(view);
            var rootCl = Java.retain(Java.cast(rView, ConstraintLayout));
            var rawCancel = rView.findViewById(resId(ctx, "action_cancel", "id"));
            var btnCopy = rFragment.mOptionCopy.value;
            var btnDelete = rFragment.mOptionDelete.value;
            var btnSelect = Java.retain(rFragment.mOptionSelect.value);
            if (!rawCancel || !btnCopy || !btnDelete || !btnSelect) {
                console.warn("[-] Missing OEM buttons in fragment_dvr_video_list");
                return;
            }
            var btnCancel = Java.cast(rawCancel, Button);

            var bgRes = resId(ctx, "option_button_two_states_bg", "drawable");
            var btnHeight = Java.cast(btnCopy.getLayoutParams(), ViewGroupLayoutParams).height.value;
            var dp100 = dpToPx(ctx, 100);
            var margin20 = dpToPx(ctx, 20);

            // --- Shift action_cancel slightly left so 5 buttons fit cleanly ---
            var cancelLp = Java.cast(btnCancel.getLayoutParams(), ConstraintLayoutLP);
            var curCancelMargin = cancelLp.getMarginStart();
            var newCancelMargin = Math.max(dpToPx(ctx, 180), curCancelMargin - dpToPx(ctx, 105));
            cancelLp.setMarginStart(newCancelMargin);
            btnCancel.setLayoutParams(cancelLp);

            // --- Create "Оставить" button (edit bar, between "На USB" and "Удалить") ---
            var btnKeep = Java.retain(Button.$new(ctx));
            var idKeep = View.generateViewId();
            btnKeep.setId(idKeep);
            btnKeep.setText(JavaString.$new("Оставить"));
            btnKeep.setAllCaps(false);
            btnKeep.setTextSize(0, btnCopy.getTextSize());
            btnKeep.setTextColor.overload("android.content.res.ColorStateList").call(btnKeep, btnCopy.getTextColors());
            btnKeep.setGravity(17);
            btnKeep.setSingleLine(true);
            btnKeep.setMinWidth(dp100);
            btnKeep.setPadding(dpToPx(ctx, 18), 0, dpToPx(ctx, 18), 0);
            if (bgRes > 0) btnKeep.setBackgroundResource(bgRes);
            btnKeep.setVisibility(8);
            btnKeep.setEnabled(false);

            var keepLp = ConstraintLayoutLP.$new(-2, btnHeight);
            keepLp.startToEnd.value = btnCopy.getId();
            keepLp.bottomToBottom.value = btnCancel.getId();
            keepLp.setMarginStart(margin20);
            btnKeep.setLayoutParams(keepLp);

            // Re-chain action_delete after btnKeep
            var delLp = Java.cast(btnDelete.getLayoutParams(), ConstraintLayoutLP);
            delLp.startToEnd.value = idKeep;
            btnDelete.setLayoutParams(delLp);

            // --- Create "Оставить текущий" button (normal mode, next to "Выбрать") ---
            var btnKeepCurrent = Java.retain(Button.$new(ctx));
            var idKeepCurrent = View.generateViewId();
            btnKeepCurrent.setId(idKeepCurrent);
            btnKeepCurrent.setText(JavaString.$new("Оставить текущий"));
            btnKeepCurrent.setAllCaps(false);
            btnKeepCurrent.setTextSize(0, btnSelect.getTextSize());
            btnKeepCurrent.setTextColor.overload("android.content.res.ColorStateList").call(btnKeepCurrent, btnSelect.getTextColors());
            btnKeepCurrent.setGravity(17);
            btnKeepCurrent.setSingleLine(true);
            btnKeepCurrent.setMinWidth(dp100);
            btnKeepCurrent.setPadding(dpToPx(ctx, 22), 0, dpToPx(ctx, 22), 0);
            if (bgRes > 0) btnKeepCurrent.setBackgroundResource(bgRes);
            btnKeepCurrent.setVisibility(0);
            btnKeepCurrent.setLayoutParams(ConstraintLayoutLP.$new(-2, btnHeight));

            rootCl.addView(btnKeep);
            rootCl.addView(btnKeepCurrent);

            var selectVis = (btnSelect.getVisibility() === 0);
            applyKeepCurrentLayout(ctx, btnKeepCurrent, btnSelect, selectVis);

            var keepListener = makeViewClick(function (v) {
                var listObj = rFragment.getAllSelectMedia(rFragment.mSelectGroupMap.value);
                var jsArr = [];
                for (var i = 0; i < listObj.size(); i++) {
                    jsArr.push(Java.cast(listObj.get(i), MediaBeanCls));
                }
                startKeepMediaTask(rFragment, jsArr, true);
            });
            btnKeep.setOnClickListener(keepListener);

            var keepCurrListener = makeViewClick(function (v) {
                handleKeepCurrentClick(rFragment, btnKeepCurrent);
            });
            btnKeepCurrent.setOnClickListener(keepCurrListener);

            var st = {
                fragment: rFragment,
                rootView: rView,
                rootCl: rootCl,
                btnKeep: btnKeep,
                btnKeepCurrent: btnKeepCurrent,
                btnSelect: btnSelect,
                keepListener: keepListener,
                keepCurrListener: keepCurrListener,
                optObserver: null,
                listObserver: null,
                lastSelectVisible: selectVis
            };

            // Observe LiveData directly (reliable across ART JIT/inlining)
            try {
                var vm = Java.cast(rFragment.viewModel.value, BaseVideoListViewModel);
                var lifecycleOwner = rFragment.getViewLifecycleOwner();
                st.optObserver = makeObserver(function (obj) {
                    var opt = obj ? Java.cast(obj, OptionEnum) : null;
                    syncUiState(rFragment, st, opt);
                    postMain(function () {
                        syncUiState(rFragment, st, null);
                    });
                });
                st.listObserver = makeObserver(function (obj) {
                    postMain(function () {
                        syncUiState(rFragment, st, null);
                    });
                });
                vm.optionState.value.observe(lifecycleOwner, st.optObserver);
                vm.videoList.value.observe(lifecycleOwner, st.listObserver);
            } catch (obsErr) {
                console.warn("[-] LiveData observer attach warning: " + obsErr);
            }

            fragmentStates[hash] = st;
            syncUiState(rFragment, st, null);
            console.log("[+] [UI] Attached 'Оставить' & 'Оставить текущий' to DVRVideoListFragment (hash=" + hash + ")");
        } catch (err) {
            console.error("[-] attachKeepButtons error: " + err + (err && err.stack ? "\n" + err.stack : ""));
        }
    }

    // Hook BaseVideoListFragment.initView
    try {
        BaseVideoListFragment.initView.implementation = function (view) {
            this.initView(view);
            try {
                attachKeepButtons(this, view);
            } catch (e) {
                console.error("[-] initView post-hook error: " + e);
            }
        };
        console.log("[+] [UI] BaseVideoListFragment.initView hooked");
    } catch (e) {
        console.warn("[-] Failed to hook BaseVideoListFragment.initView: " + e);
    }

    // Cleanup fragment state & listener slots on destroyView
    try {
        BaseVideoListFragment.onDestroyView.implementation = function () {
            try {
                var hash = SystemCls.identityHashCode(this);
                var st = fragmentStates[hash];
                if (st) {
                    try { if (st.btnKeep) st.btnKeep.setOnClickListener(null); } catch (e1) {}
                    try { if (st.btnKeepCurrent) st.btnKeepCurrent.setOnClickListener(null); } catch (e2) {}
                    try {
                        var vm = Java.cast(this.viewModel.value, BaseVideoListViewModel);
                        if (st.optObserver) vm.optionState.value.removeObserver(st.optObserver);
                        if (st.listObserver) vm.videoList.value.removeObserver(st.listObserver);
                    } catch (e3) {}
                    if (st.keepListener) delete viewClickSlots[st.keepListener.slotId.value];
                    if (st.keepCurrListener) delete viewClickSlots[st.keepCurrListener.slotId.value];
                    if (st.optObserver) delete liveObserverSlots[st.optObserver.slotId.value];
                    if (st.listObserver) delete liveObserverSlots[st.listObserver.slotId.value];
                    delete fragmentStates[hash];
                }
            } catch (e) {}
            this.onDestroyView();
        };
    } catch (e) {}

    // Attach immediately if DvrMainActivity & DVRVideoListFragment are already running
    postMain(function () {
        try {
            var act = DvrMainActivity.getMainActivity();
            if (act != null && !act.isDestroyed()) {
                var frags = act.getSupportFragmentManager().getFragments();
                for (var i = 0; i < frags.size(); i++) {
                    var f = frags.get(i);
                    if (BaseVideoListFragment.class.isInstance(f)) {
                        var bf = Java.cast(f, BaseVideoListFragment);
                        if (bf.getType() === 1 && bf.getView() != null) {
                            attachKeepButtons(bf, bf.getView());
                        }
                    }
                }
            }
        } catch (e) {
            console.log("[*] No pre-existing DVRVideoListFragment to attach yet (" + e + ")");
        }
    });

    console.log("[*] ================================================================");
    console.log("[*] VOYAH H53: MonzaDVR Keep-Video Hook Ready.");
    console.log("[*] ================================================================");
});
