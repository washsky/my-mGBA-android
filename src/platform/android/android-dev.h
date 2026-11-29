/* SPDX-License-Identifier: MPL-2.0 */
#ifndef MGBA_ANDROID_DEV_H
#define MGBA_ANDROID_DEV_H

#include <mgba/core/core.h>

enum mAndroidDevAction {
    ANDROID_DEV_STATUS, ANDROID_DEV_INSPECT, ANDROID_DEV_STEP, ANDROID_DEV_START, ANDROID_DEV_STOP
};

void mAndroidDevCommand(struct mCore*, enum mAndroidDevAction, uint32_t address,
    const char* source, size_t sourceSize, char* output, size_t capacity);
void mAndroidDevFrame(void);
void mAndroidDevStop(void);

#endif
