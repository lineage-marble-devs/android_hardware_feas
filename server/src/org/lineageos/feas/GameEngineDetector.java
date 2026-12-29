/*
 * Copyright (C) 2026 zclkkk
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.feas;

import android.content.pm.ApplicationInfo;
import android.util.ArrayMap;
import android.util.Slog;

import java.io.File;
import java.io.IOException;
import java.util.zip.ZipFile;

/**
 * Tells whether an app ships the library of a known game engine.
 *
 * Not thread safe. The first query for an app may read its APKs.
 */
final class GameEngineDetector {
    private static final String TAG = "GameEngineDetector";

    private static final String[] ENGINE_LIBRARIES = {
        // Unity
        "libunity.so",
        // Unreal Engine
        "libUE4.so",
        "libUnreal.so",
        // Cocos
        "libcocos.so",
        "libcocos2dcpp.so",
        "libcocos2djs.so",
        "libcocos2dlua.so",
        // Godot
        "libgodot_android.so",
    };

    private record Result(String sourceDir, boolean hasEngine) {}

    /** Results by package name. An update moves the app to another directory. */
    private final ArrayMap<String, Result> mResults = new ArrayMap<>();

    boolean hasGameEngine(ApplicationInfo info) {
        if (info.primaryCpuAbi == null || info.sourceDir == null) {
            // No native code
            return false;
        }
        Result result = mResults.get(info.packageName);
        if (result == null || !info.sourceDir.equals(result.sourceDir)) {
            result = new Result(info.sourceDir, findEngine(info));
            mResults.put(info.packageName, result);
        }
        return result.hasEngine;
    }

    private boolean findEngine(ApplicationInfo info) {
        for (String library : ENGINE_LIBRARIES) {
            if (new File(info.nativeLibraryDir, library).exists()) {
                return true;
            }
        }
        if ((info.flags & ApplicationInfo.FLAG_EXTRACT_NATIVE_LIBS) != 0) {
            return false;
        }
        // The libraries are loaded from the APKs directly.
        if (findEngineInApk(info.sourceDir, info.primaryCpuAbi)) {
            return true;
        }
        if (info.splitSourceDirs != null) {
            for (String split : info.splitSourceDirs) {
                if (findEngineInApk(split, info.primaryCpuAbi)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean findEngineInApk(String path, String abi) {
        try (ZipFile apk = new ZipFile(path)) {
            for (String library : ENGINE_LIBRARIES) {
                if (apk.getEntry("lib/" + abi + "/" + library) != null) {
                    return true;
                }
            }
        } catch (IOException e) {
            Slog.w(TAG, "Cannot read " + path, e);
        }
        return false;
    }
}
