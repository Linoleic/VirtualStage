package com.virtualstage.daemon;

import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.view.Surface;

interface IStageUserService {
    void destroy();
    String executeCommand(String cmdLine);
    void openStream(String cmdLine, in ParcelFileDescriptor remoteFd);
    String attachPreviewSurface(int displayId, in Surface surface, IBinder deathToken);
    void detachPreviewSurface(int displayId, IBinder deathToken);
    String queryPreviewSurfaceState(int displayId, IBinder deathToken);
}
