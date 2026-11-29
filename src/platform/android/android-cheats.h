/* SPDX-License-Identifier: MPL-2.0 */
#ifndef MGBA_ANDROID_CHEATS_H
#define MGBA_ANDROID_CHEATS_H
#include <mgba/core/core.h>
enum { ANDROID_BACKUP_PROGRESS = 1, ANDROID_BACKUP_CHEATS = 2 };
bool mAndroidCheatValidate(struct mCore*, const char* code, const char* directives, char* error, size_t capacity);
size_t mAndroidCheatDeduplicate(struct mCore*);
char* mAndroidCheatList(struct mCore*);
bool mAndroidCheatChange(struct mCore*, int action, int index, int type, bool enabled,
    const char* name, const char* text, unsigned backups, char* error, size_t capacity);
bool mAndroidCheatExport(struct mCore*, char* output, size_t capacity);
#endif
