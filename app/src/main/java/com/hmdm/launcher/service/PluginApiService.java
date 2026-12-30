/*
 * Headwind MDM: Open Source Android MDM Software
 * https://h-mdm.com
 *
 * Copyright (C) 2019 Headwind Solutions LLC (http://h-sms.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.hmdm.launcher.service;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;

import androidx.annotation.Nullable;

import com.hmdm.IMdmApi;
import com.hmdm.IMdmApiCallback;
import com.hmdm.launcher.BuildConfig;
import com.hmdm.launcher.Const;
import com.hmdm.launcher.helper.ConfigUpdater;
import com.hmdm.launcher.helper.SettingsHelper;
import com.hmdm.launcher.json.Application;
import com.hmdm.launcher.json.PushMessage;
import com.hmdm.launcher.json.RemoteFile;
import com.hmdm.launcher.json.RemoteLogItem;
import com.hmdm.launcher.pro.ProUtils;
import com.hmdm.launcher.util.DeviceInfoProvider;
import com.hmdm.launcher.util.RemoteLogger;
import com.hmdm.launcher.util.Utils;
import com.hmdm.launcher.worker.PushNotificationProcessor;

import java.util.Arrays;

public class PluginApiService extends Service {
    // Data keys
    public static final String KEY_SERVER_HOST = "SERVER_HOST";
    public static final String KEY_SECONDARY_SERVER_HOST = "SECONDARY_SERVER_HOST";
    public static final String KEY_SERVER_PATH = "SERVER_PATH";
    public static final String KEY_DEVICE_ID = "DEVICE_ID";
    public static final String KEY_CUSTOM_1 = "CUSTOM_1";
    public static final String KEY_CUSTOM_2 = "CUSTOM_2";
    public static final String KEY_CUSTOM_3 = "CUSTOM_3";
    public static final String KEY_IMEI = "IMEI";
    public static final String KEY_SERIAL = "SERIAL";
    public static final String KEY_IS_MANAGED = "IS_MANAGED";
    public static final String KEY_IS_KIOSK = "IS_KIOSK";
    public static final String KEY_ERROR = "ERROR";

    // Error types reported through IMdmApiCallback
    private static final int ERR_SERVER = 1;
    private static final int ERR_NETWORK = 2;
    private static final int ERR_DOWNLOAD = 1;
    private static final int ERR_INSTALL = 2;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return mBinder;
    }

    // Applications may only access their own preferences.
    // Must be called from the binder thread handling the request
    private boolean isCallerPackage(String packageId) {
        String[] packages = getPackageManager().getPackagesForUid(Binder.getCallingUid());
        if (packages != null && Arrays.asList(packages).contains(packageId)) {
            return true;
        }
        Log.w(Const.LOG_TAG, "Access to preferences of " + packageId + " denied for UID " + Binder.getCallingUid());
        return false;
    }

    private final IMdmApi.Stub mBinder = new IMdmApi.Stub() {

        @Override
        public int getVersion() {
            // 1.1.9 - introduces forceConfigUpdateWithCallback().
            // Keep in sync with MDMService.CALLBACK_VERSION on the client/SDK side.
            // If this is renumbered when merged upstream, bump CALLBACK_VERSION to match.
            return 119;
        }

        @Override
        public Bundle queryConfig() {
            return queryPrivilegedConfig(null);
        }

        @Override
        public Bundle queryPrivilegedConfig(String apiKey) {
            SettingsHelper settingsHelper = SettingsHelper.getInstance(PluginApiService.this);
            if ( settingsHelper.getConfig() == null ) {
                // This shouldn't happen!
                return null;
            } else {
                Bundle bundle = new Bundle();
                bundle.putString(KEY_SERVER_HOST, settingsHelper.getBaseUrl());
                bundle.putString(KEY_SECONDARY_SERVER_HOST, settingsHelper.getSecondaryBaseUrl());
                bundle.putString(KEY_SERVER_PATH, settingsHelper.getServerProject());
                bundle.putString(KEY_DEVICE_ID, settingsHelper.getDeviceId());
                bundle.putBoolean(KEY_IS_MANAGED, Utils.isDeviceOwner(PluginApiService.this));
                bundle.putBoolean(KEY_IS_KIOSK, ProUtils.isKioskModeRunning(PluginApiService.this));
                if (settingsHelper.getConfig().getCustom1() != null) {
                    bundle.putString(KEY_CUSTOM_1, settingsHelper.getConfig().getCustom1());
                }
                if (settingsHelper.getConfig().getCustom2() != null) {
                    bundle.putString(KEY_CUSTOM_2, settingsHelper.getConfig().getCustom2());
                }
                if (settingsHelper.getConfig().getCustom3() != null) {
                    bundle.putString(KEY_CUSTOM_3, settingsHelper.getConfig().getCustom3());
                }
                if (apiKey != null) {
                    if (apiKey.equals(BuildConfig.LIBRARY_API_KEY)) {
                        // IMEI and serial are set only to authorized requests
                        bundle.putString(KEY_IMEI, DeviceInfoProvider.getImei(PluginApiService.this));
                        bundle.putString(KEY_SERIAL, DeviceInfoProvider.getSerialNumber());
                    } else {
                        bundle.putString(KEY_ERROR, "KEY_NOT_MATCH");
                    }
                }

                return bundle;
            }
        }

        @Override
        public void log(long timestamp, int level, String packageId, String message) {
            Log.i(Const.LOG_TAG, "Got a log item from " + packageId);
            RemoteLogItem item = new RemoteLogItem();
            item.setTimestamp(timestamp);
            item.setLogLevel(level);
            item.setPackageId(packageId);
            item.setMessage(message);
            RemoteLogger.postLog(PluginApiService.this, item);
        }

        @Override
        public String queryAppPreference(String packageId, String attr) {
            if (!isCallerPackage(packageId)) {
                return null;
            }
            SettingsHelper settingsHelper = SettingsHelper.getInstance(PluginApiService.this);
            if ( settingsHelper.getConfig() == null ) {
                // This shouldn't happen!
                return null;
            }
            return settingsHelper.getAppPreference(packageId, attr);
        }

        @Override
        public boolean setAppPreference(String packageId, String attr, String value) {
            if (!isCallerPackage(packageId)) {
                return false;
            }
            SettingsHelper settingsHelper = SettingsHelper.getInstance(PluginApiService.this);
            if ( settingsHelper.getConfig() == null ) {
                // This shouldn't happen!
                return false;
            }
            return settingsHelper.setAppPreference(packageId, attr, value);
        }

        @Override
        public void commitAppPreferences(String packageId) {
            if (!isCallerPackage(packageId)) {
                return;
            }
            SettingsHelper settingsHelper = SettingsHelper.getInstance(PluginApiService.this);
            if ( settingsHelper.getConfig() == null ) {
                // This shouldn't happen!
                return;
            }
            settingsHelper.commitAppPreferences(packageId);
        }

        @Override
        public void setCustom(int number, String value) {
            SettingsHelper settingsHelper = SettingsHelper.getInstance(PluginApiService.this);
            if ( settingsHelper.getConfig() == null ) {
                // This shouldn't happen!
                return;
            }
            switch (number) {
                case 1:
                    settingsHelper.getConfig().setCustom1(value);
                    settingsHelper.setUserCustom1(value);
                    break;
                case 2:
                    settingsHelper.getConfig().setCustom2(value);
                    settingsHelper.setUserCustom2(value);
                    break;
                case 3:
                    settingsHelper.getConfig().setCustom3(value);
                    settingsHelper.setUserCustom3(value);
                    break;
            }
        }

        @Override
        public void forceConfigUpdate() {
            // userInteraction is set to true so the applications are also updated unrelated from the app update schedule
            ConfigUpdater.forceConfigUpdate(PluginApiService.this, null, true);
        }

        @Override
        public void forceConfigUpdateWithCallback(final IMdmApiCallback callback) {
            if (callback == null) {
                forceConfigUpdate();
                return;
            }
            // ConfigUpdater starts an AsyncTask which must be launched from the main thread,
            // but binder transactions arrive on a binder thread - so post the kickoff.
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    ConfigUpdater.forceConfigUpdate(PluginApiService.this,
                            new CallbackUINotifier(callback), true);
                }
            });
        }

        @Override
        public boolean sendPush(String apiKey, String type, String payload) {
            if (!apiKey.equals(BuildConfig.LIBRARY_API_KEY)) {
                return false;
            }
            PushMessage message = new PushMessage();
            message.setMessageType(type);
            message.setPayload(payload);
            PushNotificationProcessor.process(message, PluginApiService.this);
            return true;
        }
    };

    /**
     * Adapts ConfigUpdater.UINotifier events onto a cross-process IMdmApiCallback.
     * Every call is guarded against RemoteException because the connected client
     * may die at any time during a long-running configuration update.
     */
    private static class CallbackUINotifier implements ConfigUpdater.UINotifier {
        private final IMdmApiCallback callback;

        CallbackUINotifier(IMdmApiCallback callback) {
            this.callback = callback;
        }

        @Override
        public void onConfigUpdateStart() {
            try { callback.onConfigUpdateStart(); } catch (RemoteException ignored) {}
        }

        @Override
        public void onConfigUpdateServerError(String errorText) {
            try { callback.onConfigUpdateError(ERR_SERVER, errorText); } catch (RemoteException ignored) {}
        }

        @Override
        public void onConfigUpdateNetworkError(String errorText) {
            try { callback.onConfigUpdateError(ERR_NETWORK, errorText); } catch (RemoteException ignored) {}
        }

        @Override
        public void onConfigLoaded() {
            try { callback.onConfigLoaded(); } catch (RemoteException ignored) {}
        }

        @Override
        public void onPoliciesUpdated() {
            try { callback.onPoliciesUpdated(); } catch (RemoteException ignored) {}
        }

        @Override
        public void onFileDownloading(RemoteFile remoteFile) {
            try { callback.onFileDownloading(remoteFile != null ? remoteFile.getPath() : null); } catch (RemoteException ignored) {}
        }

        @Override
        public void onDownloadProgress(int progress, long total, long current) {
            try { callback.onDownloadProgress(progress, total, current); } catch (RemoteException ignored) {}
        }

        @Override
        public void onFileDownloadError(RemoteFile remoteFile) {
            try { callback.onFileError(ERR_DOWNLOAD, remoteFile != null ? remoteFile.getPath() : null); } catch (RemoteException ignored) {}
        }

        @Override
        public void onFileInstallError(RemoteFile remoteFile) {
            try { callback.onFileError(ERR_INSTALL, remoteFile != null ? remoteFile.getPath() : null); } catch (RemoteException ignored) {}
        }

        @Override
        public void onAppUpdateStart() {
            try { callback.onAppUpdateStart(); } catch (RemoteException ignored) {}
        }

        @Override
        public void onAppRemoving(Application application) {
            try { callback.onAppRemoving(application != null ? application.getPkg() : null,
                    application != null ? application.getName() : null); } catch (RemoteException ignored) {}
        }

        @Override
        public void onAppDownloading(Application application) {
            try { callback.onAppDownloading(application != null ? application.getPkg() : null,
                    application != null ? application.getName() : null); } catch (RemoteException ignored) {}
        }

        @Override
        public void onAppInstalling(Application application) {
            try { callback.onAppInstalling(application != null ? application.getPkg() : null,
                    application != null ? application.getName() : null); } catch (RemoteException ignored) {}
        }

        @Override
        public void onAppDownloadError(Application application) {
            try { callback.onAppError(ERR_DOWNLOAD, application != null ? application.getPkg() : null); } catch (RemoteException ignored) {}
        }

        @Override
        public void onAppInstallError(String packageName) {
            try { callback.onAppError(ERR_INSTALL, packageName); } catch (RemoteException ignored) {}
        }

        @Override
        public void onAppInstallComplete(String packageName) {
            try { callback.onAppInstallComplete(packageName); } catch (RemoteException ignored) {}
        }

        @Override
        public void onConfigUpdateComplete() {
            try { callback.onConfigUpdateComplete(); } catch (RemoteException ignored) {}
        }

        @Override
        public void onAllAppInstallComplete() {
            try { callback.onAllAppInstallComplete(); } catch (RemoteException ignored) {}
        }
    }
}
