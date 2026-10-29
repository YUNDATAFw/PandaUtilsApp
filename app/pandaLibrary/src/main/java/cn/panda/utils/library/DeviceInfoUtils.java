package cn.panda.utils.library;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Process;
import android.os.StatFs;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Enumeration;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 增强版设备硬件和软件信息工具类
 * <p>
 * 修复无效导入、BatteryManager API错误,移除第三方依赖,兼容低版本Android
 * </p>
 * <p>
 * 适用场景: Android 手表/手机设备信息采集、设备诊断、日志上报、用户画像等
 * </p>
 *
 * @author Wave Music
 * @version 1.0.0
 * @since API 24 (Android 7.0)
 */
public class DeviceInfoUtils {

    private static final String TAG = "DeviceInfoUtils";

    // ==================== 一、系统基础信息 ====================

    /**
     * 获取系统编译版本
     *
     * @return 系统编译版本字符串
     */
    public static String getBuildVersion() {
        return Build.DISPLAY;
    }

    /**
     * 获取设备主板信息
     *
     * @return 主板信息
     */
    public static String getBoard() {
        return Build.BOARD;
    }

    /**
     * 获取设备品牌
     *
     * @return 设备品牌(如 samsung、Xiaomi)
     */
    public static String getBrand() {
        return Build.BRAND;
    }

    /**
     * 获取系统启动时间(毫秒)
     *
     * @return 系统启动时间戳(毫秒)
     */
    public static long getBootTime() {
        return System.currentTimeMillis() - Process.getElapsedCpuTime();
    }

    /**
     * 获取时区信息
     *
     * @return 时区信息(如 Asia/Shanghai (中国标准时间))
     */
    public static String getTimeZone() {
        TimeZone timeZone = TimeZone.getDefault();
        return timeZone.getID() + " (" + timeZone.getDisplayName() + ")";
    }

    /**
     * 获取应用安装时间
     *
     * @param context 上下文对象
     * @return 格式化后的安装时间字符串
     */
    public static String getAppInstallTime(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo packageInfo = pm.getPackageInfo(context.getPackageName(), 0);
            long installTime = packageInfo.firstInstallTime;
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
            return sdf.format(new Date(installTime));
        } catch (PackageManager.NameNotFoundException e) {
            e.printStackTrace();
            return "未知";
        }
    }

    /**
     * 获取应用签名MD5值
     *
     * @param context 上下文对象
     * @return 签名MD5值
     */
    @SuppressLint("PackageManagerGetSignatures")
    public static String getAppSignatureMD5(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo packageInfo;

            // Android 11+ 适配
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo = pm.getPackageInfo(context.getPackageName(),
                        PackageManager.GET_SIGNING_CERTIFICATES);
            } else {
                packageInfo = pm.getPackageInfo(context.getPackageName(),
                        PackageManager.GET_SIGNATURES);
            }

            byte[] signature;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                signature = packageInfo.signingInfo.getApkContentsSigners()[0].toByteArray();
            } else {
                signature = packageInfo.signatures[0].toByteArray();
            }

            // 计算MD5
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(signature);
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            e.printStackTrace();
            return "未知";
        }
    }

    /**
     * 判断设备是否支持NFC
     *
     * @param context 上下文对象
     * @return 是否支持NFC
     */
    public static boolean isNfcSupported(Context context) {
        return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_NFC);
    }

    /**
     * 判断设备是否支持蓝牙
     *
     * @param context 上下文对象
     * @return 是否支持蓝牙
     */
    public static boolean isBluetoothSupported(Context context) {
        return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH);
    }

    /**
     * 判断设备是否支持WiFi
     *
     * @param context 上下文对象
     * @return 是否支持WiFi
     */
    public static boolean isWifiSupported(Context context) {
        return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_WIFI);
    }

    // ==================== 二、硬件信息 ====================

    /**
     * 获取GPU型号
     *
     * @return GPU型号
     */
    public static String getGpuModel() {
        try {
            // 尝试读取 EGL renderer
            Class<?> systemProperties = Class.forName("android.os.SystemProperties");
            Method get = systemProperties.getMethod("get", String.class);

            String renderer = (String) get.invoke(null, "ro.hardware.egl.renderer");
            if (renderer != null && !renderer.isEmpty()) {
                return renderer;
            }

            // 降级读取 debug.egl.renderer
            renderer = (String) get.invoke(null, "debug.egl.renderer");
            if (renderer != null && !renderer.isEmpty()) {
                return renderer;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return "未知";
    }

    /**
     * 获取可用内存大小(单位:GB)
     *
     * @param context 上下文对象
     * @return 可用内存(GB)
     */
    public static String getAvailableMemory(Context context) {
        ActivityManager activityManager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo memoryInfo = new ActivityManager.MemoryInfo();
        activityManager.getMemoryInfo(memoryInfo);

        long availableBytes = memoryInfo.availMem;
        double availableGB = availableBytes / (1024.0 * 1024 * 1024);
        return String.format("%.2f GB", availableGB);
    }

    /**
     * 获取扩展存储(SD卡)总容量(单位:GB)
     *
     * @return 扩展存储总容量(GB)
     */
    public static String getExternalStorageTotal() {
        if (!isExternalStorageMounted()) {
            return "未挂载";
        }

        try {
            StatFs statFs = new StatFs(android.os.Environment.getExternalStorageDirectory().getPath());
            long blockSize = statFs.getBlockSizeLong();
            long totalBlocks = statFs.getBlockCountLong();
            long totalBytes = blockSize * totalBlocks;
            double totalGB = totalBytes / (1024.0 * 1024 * 1024);
            return String.format("%.2f GB", totalGB);
        } catch (Exception e) {
            e.printStackTrace();
            return "未知";
        }
    }

    /**
     * 获取扩展存储(SD卡)可用容量(单位:GB)
     *
     * @return 扩展存储可用容量(GB)
     */
    public static String getExternalStorageAvailable() {
        if (!isExternalStorageMounted()) {
            return "未挂载";
        }

        try {
            StatFs statFs = new StatFs(android.os.Environment.getExternalStorageDirectory().getPath());
            long blockSize = statFs.getBlockSizeLong();
            long availableBlocks = statFs.getAvailableBlocksLong();
            long availableBytes = blockSize * availableBlocks;
            double availableGB = availableBytes / (1024.0 * 1024 * 1024);
            return String.format("%.2f GB", availableGB);
        } catch (Exception e) {
            e.printStackTrace();
            return "未知";
        }
    }

    /**
     * 检查外部存储是否已挂载
     *
     * @return 是否已挂载
     */
    private static boolean isExternalStorageMounted() {
        String state = android.os.Environment.getExternalStorageState();
        return android.os.Environment.MEDIA_MOUNTED.equals(state);
    }

    /**
     * 获取传感器数量
     *
     * @param context 上下文对象
     * @return 传感器数量
     */
    public static int getSensorCount(Context context) {
        android.hardware.SensorManager sensorManager =
                (android.hardware.SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        return sensorManager.getSensorList(android.hardware.Sensor.TYPE_ALL).size();
    }

    /**
     * 获取电池健康状态
     *
     * @param context 上下文对象
     * @return 电池健康状态(良好/过温/已损坏/过压/未知故障/未知状态)
     */
    public static String getBatteryHealth(Context context) {
        Intent intent = context.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (intent == null) {
            return "未知状态";
        }

        int health = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN);
        switch (health) {
            case BatteryManager.BATTERY_HEALTH_GOOD:
                return "良好";
            case BatteryManager.BATTERY_HEALTH_OVERHEAT:
                return "过温";
            case BatteryManager.BATTERY_HEALTH_DEAD:
                return "已损坏";
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE:
                return "过压";
            case BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE:
                return "未知故障";
            default:
                return "未知状态";
        }
    }

    /**
     * 获取电池充电状态
     *
     * @param context 上下文对象
     * @return 充电状态(充电中/放电中/已充满/未充电/未知状态)
     */
    public static String getBatteryChargingState(Context context) {
        Intent intent = context.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (intent == null) {
            return "未知状态";
        }

        int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
        switch (status) {
            case BatteryManager.BATTERY_STATUS_CHARGING:
                return "充电中";
            case BatteryManager.BATTERY_STATUS_DISCHARGING:
                return "放电中";
            case BatteryManager.BATTERY_STATUS_FULL:
                return "已充满";
            case BatteryManager.BATTERY_STATUS_NOT_CHARGING:
                return "未充电";
            default:
                return "未知状态";
        }
    }

    // ==================== 三、网络信息 ====================

    /**
     * 获取当前网络类型
     *
     * @param context 上下文对象
     * @return 网络类型(WiFi/4G/5G/无网络等)
     */
    @SuppressLint("MissingPermission")
    public static String getNetworkType(Context context) {
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo activeNetwork = cm.getActiveNetworkInfo();

        if (activeNetwork == null || !activeNetwork.isConnected()) {
            return "无网络";
        }

        int type = activeNetwork.getType();
        if (type == ConnectivityManager.TYPE_WIFI) {
            return "WiFi";
        } else if (type == ConnectivityManager.TYPE_MOBILE) {
            TelephonyManager tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            int networkType = tm.getDataNetworkType();

            switch (networkType) {
                case TelephonyManager.NETWORK_TYPE_LTE:
                    return "4G";
                case TelephonyManager.NETWORK_TYPE_NR:
                    return "5G";
                case TelephonyManager.NETWORK_TYPE_HSPAP:
                case TelephonyManager.NETWORK_TYPE_HSUPA:
                case TelephonyManager.NETWORK_TYPE_HSDPA:
                case TelephonyManager.NETWORK_TYPE_UMTS:
                    return "3G";
                case TelephonyManager.NETWORK_TYPE_EDGE:
                case TelephonyManager.NETWORK_TYPE_GPRS:
                    return "2G";
                default:
                    return "移动网络";
            }
        }

        return "未知";
    }

    /**
     * 获取本地IP地址(WiFi下有效)
     *
     * @return 本地IP地址
     */
    public static String getLocalIpAddress() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface iface = interfaces.nextElement();
                Enumeration<InetAddress> addresses = iface.getInetAddresses();

                while (addresses.hasMoreElements()) {
                    InetAddress addr = addresses.nextElement();
                    if (!addr.isLoopbackAddress() && addr.getHostAddress().indexOf(':') == -1) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return "未知";
    }

    /**
     * 获取MAC地址
     * <p>
     * Android 10+ 返回固定值 02:00:00:00:00:00
     * </p>
     *
     * @param context 上下文对象
     * @return MAC地址
     */
    @SuppressLint("HardwareIds")
    public static String getMacAddress(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android 10+ 返回固定值
            return "02:00:00:00:00:00";
        }

        try {
            WifiManager wifiManager = (WifiManager) context.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wifiManager != null) {
                WifiInfo wifiInfo = wifiManager.getConnectionInfo();
                String mac = wifiInfo.getMacAddress();
                if (mac != null && !mac.equals("02:00:00:00:00:00")) {
                    return mac;
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }

        return "未知";
    }

    // ==================== 四、原有核心方法 ====================

    /**
     * 获取系统版本名称(如Android 14)
     *
     * @return 系统版本名称
     */
    public static String getSystemVersionName() {
        return Build.VERSION.RELEASE;
    }

    /**
     * 获取SDK版本号(如34对应Android 14)
     *
     * @return SDK版本号
     */
    public static int getSystemSdkVersion() {
        return Build.VERSION.SDK_INT;
    }

    /**
     * 获取设备名称
     *
     * @return 设备名称
     */
    public static String getDeviceName() {
        return Build.DEVICE;
    }

    /**
     * 获取制造商(如小米、华为)
     *
     * @return 制造商名称
     */
    public static String getManufacturer() {
        return Build.MANUFACTURER;
    }

    /**
     * 获取设备型号(如MI 14)
     *
     * @return 设备型号
     */
    public static String getModel() {
        return Build.MODEL;
    }

    /**
     * 获取Android ID
     * <p>
     * Android 8+ 无需 READ_PHONE_STATE 权限
     * </p>
     *
     * @param context 上下文对象
     * @return Android ID
     */
    @SuppressLint("HardwareIds")
    public static String getAndroidId(Context context) {
        return Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
    }

    /**
     * 获取应用版本名称(如1.0.0)
     *
     * @param context 上下文对象
     * @return 应用版本名称
     */
    public static String getAppVersionName(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo packageInfo = pm.getPackageInfo(context.getPackageName(), 0);
            return packageInfo.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            e.printStackTrace();
            return "未知";
        }
    }

    /**
     * 获取应用版本号
     *
     * @param context 上下文对象
     * @return 应用版本号
     */
    public static long getAppVersionCode(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo packageInfo = pm.getPackageInfo(context.getPackageName(), 0);

            // Android 9+ 使用 getLongVersionCode()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return packageInfo.getLongVersionCode();
            } else {
                return packageInfo.versionCode;
            }
        } catch (PackageManager.NameNotFoundException e) {
            e.printStackTrace();
            return -1;
        }
    }

    /**
     * 获取设备语言和地区
     *
     * @return 语言地区(如 zh-CN)
     */
    public static String getLanguageAndRegion() {
        return Locale.getDefault().toLanguageTag();
    }

    /**
     * 判断设备是否Root
     *
     * @return 是否Root
     */
    public static boolean isDeviceRooted() {
        String[] paths = {
                "/system/bin/",
                "/system/xbin/",
                "/sbin/",
                "/su/bin/"
        };

        for (String path : paths) {
            File suFile = new File(path + "su");
            if (suFile.exists() && suFile.canExecute()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 获取CPU架构(如arm64-v8a)
     *
     * @return CPU架构
     */
    public static String getCpuAbi() {
        return Build.SUPPORTED_ABIS[0];
    }

    /**
     * 获取CPU核心数
     *
     * @return CPU核心数
     */
    public static int getCpuCoreCount() {
        return Runtime.getRuntime().availableProcessors();
    }

    /**
     * 获取CPU型号
     *
     * @return CPU型号
     */
    public static String getCpuModel() {
        try {
            BufferedReader reader = new BufferedReader(new FileReader("/proc/cpuinfo"));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.toLowerCase().contains("hardware")) {
                    reader.close();
                    String[] parts = line.split(":");
                    if (parts.length > 1) {
                        return parts[1].trim();
                    }
                }
            }
            reader.close();
        } catch (IOException e) {
            e.printStackTrace();
        }
        return "未知";
    }

    /**
     * 获取总内存大小(单位:GB)
     *
     * @param context 上下文对象
     * @return 总内存(GB)
     */
    public static String getTotalMemory(Context context) {
        ActivityManager activityManager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo memoryInfo = new ActivityManager.MemoryInfo();
        activityManager.getMemoryInfo(memoryInfo);

        long totalBytes = memoryInfo.totalMem;
        double totalGB = totalBytes / (1024.0 * 1024 * 1024);
        return String.format("%.2f GB", totalGB);
    }

    /**
     * 获取屏幕分辨率(如1080x2400)
     *
     * @param context 上下文对象
     * @return 屏幕分辨率
     */
    public static String getScreenResolution(Context context) {
        WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        Display display = wm.getDefaultDisplay();
        DisplayMetrics metrics = new DisplayMetrics();
        display.getRealMetrics(metrics);

        return metrics.widthPixels + "x" + metrics.heightPixels;
    }

    /**
     * 获取屏幕密度(如320dpi)
     *
     * @param context 上下文对象
     * @return 屏幕密度
     */
    public static String getScreenDensity(Context context) {
        return context.getResources().getDisplayMetrics().densityDpi + "dpi";
    }

    /**
     * 获取内部存储总容量(单位:GB)
     *
     * @return 内部存储总容量(GB)
     */
    public static String getInternalStorageTotal() {
        try {
            StatFs statFs = new StatFs(android.os.Environment.getDataDirectory().getPath());
            long blockSize = statFs.getBlockSizeLong();
            long totalBlocks = statFs.getBlockCountLong();
            long totalBytes = blockSize * totalBlocks;
            double totalGB = totalBytes / (1024.0 * 1024 * 1024);
            return String.format("%.2f GB", totalGB);
        } catch (Exception e) {
            e.printStackTrace();
            return "未知";
        }
    }

    /**
     * 获取内部存储可用容量(单位:GB)
     *
     * @return 内部存储可用容量(GB)
     */
    public static String getInternalStorageAvailable() {
        try {
            StatFs statFs = new StatFs(android.os.Environment.getDataDirectory().getPath());
            long blockSize = statFs.getBlockSizeLong();
            long availableBlocks = statFs.getAvailableBlocksLong();
            long availableBytes = blockSize * availableBlocks;
            double availableGB = availableBytes / (1024.0 * 1024 * 1024);
            return String.format("%.2f GB", availableGB);
        } catch (Exception e) {
            e.printStackTrace();
            return "未知";
        }
    }

    /**
     * 获取电池当前电量
     *
     * @param context 上下文对象
     * @return 电池电量(如 80%)
     */
    public static String getBatteryLevel(Context context) {
        Intent intent = context.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (intent == null) {
            return "未知";
        }

        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);

        if (level == -1 || scale == -1) {
            return "未知";
        }

        int percentage = (int) ((level / (float) scale) * 100);
        return percentage + "%";
    }
}
