package com.virtualstage.daemon;

import android.os.ParcelFileDescriptor;

interface IStageUserService {
    void destroy();
    String executeCommand(String cmdLine);
    void openStream(String cmdLine, in ParcelFileDescriptor remoteFd);
}
