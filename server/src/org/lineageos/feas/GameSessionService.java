/*
 * Copyright (C) 2026 zclkkk
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.feas;

import android.app.ActivityManager;
import android.app.GameManager;
import android.app.GameModeConfiguration;
import android.app.GameModeInfo;
import android.app.IGameManagerService;
import android.app.IGameModeListener;
import android.app.UidObserver;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.IServiceCallback;
import android.os.Process;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.os.SystemProperties;
import android.os.UserHandle;
import android.util.ArraySet;
import android.util.Slog;

import com.android.server.ServiceThread;
import com.android.server.SystemService;

import java.util.Locale;

import vendor.lineage.framepolicy.GameSession;
import vendor.lineage.framepolicy.IFramePolicy;

/**
 * Reports the game in the foreground to the frame policy service.
 *
 * Many games do not declare the game category. An app without any category counts as a game if it
 * ships a known game engine, and persist.sys.feas.games lists further packages by hand. Their
 * category stays as it is: with CATEGORY_GAME, SurfaceFlinger would hold a game that never calls
 * setFrameRate() to the default game frame rate of 60 fps.
 */
public class GameSessionService extends SystemService {
    private static final String TAG = "GameSessionService";

    private static final String FRAME_POLICY = IFramePolicy.DESCRIPTOR + "/default";

    // Packages separated by commas, each with an optional ":perf" or ":bat" for the game mode
    private static final String PROPERTY_GAMES = "persist.sys.feas.games";

    private final PackageManager mPackageManager;
    private final Runnable mPublish = this::publish;
    private Handler mHandler;
    private IGameManagerService mGameManager;

    // Everything below is only used on the handler.
    private final GameEngineDetector mEngineDetector = new GameEngineDetector();
    private final ArraySet<Integer> mTopUids = new ArraySet<>();
    private IFramePolicy mFramePolicy;
    // Whether the frame policy service is known to hold no session
    private boolean mSessionCleared;

    public GameSessionService(Context context) {
        super(context);
        mPackageManager = context.getPackageManager();
    }

    @Override
    public void onStart() {}

    @Override
    public void onBootPhase(int phase) {
        // The game manager starts after the services of the device.
        if (phase != PHASE_DEVICE_SPECIFIC_SERVICES_READY
                || !ServiceManager.isDeclared(FRAME_POLICY)) {
            return;
        }
        final ServiceThread thread = new ServiceThread(TAG, Process.THREAD_PRIORITY_BACKGROUND,
                true /* allowIo */);
        thread.start();
        mHandler = new Handler(thread.getLooper());
        mGameManager = IGameManagerService.Stub.asInterface(
                ServiceManager.getService(Context.GAME_SERVICE));

        try {
            // With the cut point, only changes to and from the top are reported.
            ActivityManager.getService().registerUidObserver(new UidObserver() {
                @Override
                public void onUidStateChanged(int uid, int procState, long procStateSeq,
                        int capability) {
                    final boolean top = procState == ActivityManager.PROCESS_STATE_TOP;
                    mHandler.post(() -> setTop(uid, top));
                }

                @Override
                public void onUidGone(int uid, boolean disabled) {
                    mHandler.post(() -> setTop(uid, false));
                }
            }, ActivityManager.UID_OBSERVER_PROCSTATE | ActivityManager.UID_OBSERVER_GONE,
                    ActivityManager.PROCESS_STATE_TOP, null);

            if (mGameManager != null) {
                mGameManager.addGameModeListener(new IGameModeListener.Stub() {
                    @Override
                    public void onGameModeChanged(String packageName, int from, int to,
                            int userId) {
                        schedulePublish();
                    }
                });
            }

            ServiceManager.registerForNotifications(FRAME_POLICY, new IServiceCallback.Stub() {
                @Override
                public void onRegistration(String name, IBinder binder) {
                    mHandler.post(() -> {
                        mFramePolicy = IFramePolicy.Stub.asInterface(binder);
                        // It may still hold a session from before system_server restarted.
                        mSessionCleared = false;
                        publish();
                    });
                }
            });
        } catch (RemoteException e) {
            Slog.e(TAG, "Failed to start", e);
        }
    }

    private void setTop(int uid, boolean top) {
        final boolean changed;
        if (top) {
            changed = mPackageManager.getPackagesForUid(uid) != null && mTopUids.add(uid);
        } else {
            changed = mTopUids.remove(uid);
        }
        if (changed) {
            schedulePublish();
        }
    }

    private void schedulePublish() {
        mHandler.removeCallbacks(mPublish);
        mHandler.post(mPublish);
    }

    private void publish() {
        if (mFramePolicy == null) {
            return;
        }
        // Limits for the whole CPU do not fit when more than one app is on screen.
        final GameSession session = mTopUids.size() == 1 ? getSession(mTopUids.valueAt(0)) : null;
        try {
            if (session != null) {
                mSessionCleared = false;
                mFramePolicy.setGameSession(session);
            } else if (!mSessionCleared) {
                mFramePolicy.clearGameSession();
                mSessionCleared = true;
            }
        } catch (RemoteException e) {
            // The next registration publishes again.
            mFramePolicy = null;
            Slog.w(TAG, "Failed to publish the foreground game", e);
        }
    }

    /** Returns the session for the game of the uid, or {@code null} if it is not a game. */
    private GameSession getSession(int uid) {
        final String[] packages = mPackageManager.getPackagesForUid(uid);
        if (packages == null) {
            return null;
        }
        final int userId = UserHandle.getUserId(uid);
        GameSession session = null;
        for (String packageName : packages) {
            final ApplicationInfo info;
            try {
                info = mPackageManager.getApplicationInfoAsUser(packageName,
                        PackageManager.MATCH_ALL, userId);
            } catch (PackageManager.NameNotFoundException e) {
                continue;
            }
            if (info.category == ApplicationInfo.CATEGORY_GAME) {
                return getCategorizedSession(uid, packageName, userId);
            }
            if (session != null) {
                continue;
            }
            final int listedMode = getListedGameMode(packageName);
            if (listedMode != GameManager.GAME_MODE_UNSUPPORTED) {
                session = createSession(uid, listedMode, 0);
            } else if (info.category == ApplicationInfo.CATEGORY_UNDEFINED
                    && mEngineDetector.hasGameEngine(info)) {
                session = createSession(uid, GameManager.GAME_MODE_STANDARD, 0);
            }
        }
        return session;
    }

    /** The game manager only knows the mode and the frame rate of games that have the category. */
    private GameSession getCategorizedSession(int uid, String packageName, int userId) {
        int mode = GameManager.GAME_MODE_STANDARD;
        int fps = 0;
        try {
            final GameModeInfo info = mGameManager != null
                    ? mGameManager.getGameModeInfo(packageName, userId) : null;
            if (info != null && info.getActiveGameMode() != GameManager.GAME_MODE_STANDARD) {
                mode = info.getActiveGameMode();
                final GameModeConfiguration config = info.getGameModeConfiguration(mode);
                if (config != null) {
                    fps = config.getFpsOverride();
                }
            }
        } catch (RemoteException e) {
            // Cannot happen, it runs in this process.
        }
        return createSession(uid, mode, fps);
    }

    private static GameSession createSession(int uid, int gameMode, int targetFps) {
        final GameSession session = new GameSession();
        session.uid = uid;
        session.gameMode = gameMode;
        session.targetFps = targetFps;
        return session;
    }

    /** Returns the mode of a game in persist.sys.feas.games, or GAME_MODE_UNSUPPORTED. */
    private static int getListedGameMode(String packageName) {
        for (String entry : SystemProperties.get(PROPERTY_GAMES).split(",")) {
            final String[] parts = entry.split(":", 2);
            if (!parts[0].trim().equals(packageName)) {
                continue;
            }
            return switch (parts.length > 1 ? parts[1].trim().toLowerCase(Locale.ROOT) : "") {
                case "perf", "2" -> GameManager.GAME_MODE_PERFORMANCE;
                case "bat", "3" -> GameManager.GAME_MODE_BATTERY;
                default -> GameManager.GAME_MODE_STANDARD;
            };
        }
        return GameManager.GAME_MODE_UNSUPPORTED;
    }
}
