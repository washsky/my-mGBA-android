/* SPDX-License-Identifier: MPL-2.0 */
#include "android-dev.h"

#include <lauxlib.h>
#include <lua.h>
#include <lualib.h>

#define LUA_MEMORY_LIMIT (1024U * 1024U)
#define LUA_LOG_SIZE 1200
#define LUA_INSTRUCTIONS 20000
#define LUA_MAX_SOURCE (32U * 1024U)

static struct {
    lua_State* state;
    struct mCore* core;
    size_t bytes;
    int frame;
    unsigned logCalls;
    char log[LUA_LOG_SIZE];
    char error[256];
} script;

static void* allocate(void* user, void* ptr, size_t old, size_t next) {
    UNUSED(user);
    if (!ptr) old = 0;
    if (next == 0) {
        free(ptr);
        script.bytes -= old;
        return NULL;
    }
    if (next > LUA_MEMORY_LIMIT - (script.bytes - old)) return NULL;
    void* result = realloc(ptr, next);
    if (result) script.bytes = script.bytes - old + next;
    return result;
}

static void stop(void) {
    if (script.state) lua_close(script.state);
    script.state = NULL;
    script.core = NULL;
    script.frame = LUA_NOREF;
    script.bytes = 0;
}

void mAndroidDevStop(void) {
    stop();
    script.log[0] = 0;
    script.error[0] = 0;
}

static void onBudget(lua_State* lua, lua_Debug* ar) {
    UNUSED(ar);
    luaL_error(lua, "Instruction limit exceeded");
}

static bool run(lua_State* lua) {
    script.logCalls = 0;
    lua_sethook(lua, onBudget, LUA_MASKCOUNT, LUA_INSTRUCTIONS);
    int status = lua_pcall(lua, 0, 0, 0);
    lua_sethook(lua, NULL, 0, 0);
    if (status == LUA_OK) return true;
    const char* message = lua_tostring(lua, -1);
    snprintf(script.error, sizeof(script.error), "%s", message ? message : "Lua error");
    stop();
    return false;
}

static uint32_t limitFor(struct mCore* core) {
    return core->platform(core) == mPLATFORM_GBA ? 0x0FFFFFFF : 0xFFFF;
}

static int readMemory(lua_State* lua) {
    unsigned width = lua_tointeger(lua, lua_upvalueindex(1));
    lua_Integer address = luaL_checkinteger(lua, 2);
    luaL_argcheck(lua, address >= 0 && (uint64_t) address + width - 1 <= limitFor(script.core),
        2, "address outside emulated memory");
    uint32_t result = 0;
    for (unsigned i = 0; i < width; ++i) {
        result |= (script.core->rawRead8(script.core, (uint32_t) address + i, -1) & 0xFFU) << (i * 8);
    }
    lua_pushinteger(lua, result);
    return 1;
}

static int frameNumber(lua_State* lua) {
    lua_pushinteger(lua, script.core->frameCounter(script.core));
    return 1;
}

static int addFrame(lua_State* lua) {
    if (strcmp(luaL_checkstring(lua, 2), "frame") != 0)
        return luaL_error(lua, "Only the frame callback is available");
    luaL_checktype(lua, 3, LUA_TFUNCTION);
    if (script.frame != LUA_NOREF) luaL_unref(lua, LUA_REGISTRYINDEX, script.frame);
    lua_pushvalue(lua, 3);
    script.frame = luaL_ref(lua, LUA_REGISTRYINDEX);
    return 0;
}

static int logLine(lua_State* lua) {
    size_t length;
    const char* text = luaL_checklstring(lua, 2, &length);
    if (++script.logCalls > 2) return 0;
    length = length < 240 ? length : 240;
    size_t used = strlen(script.log);
    if (used + length + 2 > sizeof(script.log)) {
        const char* newline = strchr(script.log, '\n');
        while (newline && used + length + 2 > sizeof(script.log)) {
            size_t removed = newline + 1 - script.log;
            memmove(script.log, newline + 1, used - removed + 1);
            used -= removed;
            newline = strchr(script.log, '\n');
        }
    }
    for (size_t i = 0; i < length; ++i)
        script.log[used++] = (unsigned char) text[i] < 0x20 ? ' ' : text[i];
    script.log[used++] = '\n';
    script.log[used] = 0;
    return 0;
}

static void method(lua_State* lua, const char* name, lua_CFunction fn) {
    lua_pushcfunction(lua, fn);
    lua_setfield(lua, -2, name);
}

/* Expose only core inspection and the frame event. No host file APIs or loaders. */
static int registerApi(lua_State* lua) {
    luaL_requiref(lua, "_G", luaopen_base, 1);
    lua_pop(lua, 1);
    static const char* const disabled[] = {
        "collectgarbage", "dofile", "loadfile", "load", "print", "warn",
        "pcall", "xpcall", "setmetatable", "getmetatable"
    };
    for (size_t i = 0; i < sizeof(disabled) / sizeof(*disabled); ++i) {
        lua_pushnil(lua);
        lua_setglobal(lua, disabled[i]);
    }
    luaL_requiref(lua, LUA_MATHLIBNAME, luaopen_math, 1);
    lua_pop(lua, 1);
    luaL_requiref(lua, LUA_STRLIBNAME, luaopen_string, 1);
    // String patterns execute in C, outside the Lua instruction budget.
    static const char* const omitted[] = { "find", "gmatch", "gsub", "match", "dump" };
    for (size_t i = 0; i < sizeof(omitted) / sizeof(*omitted); ++i) {
        lua_pushnil(lua);
        lua_setfield(lua, -2, omitted[i]);
    }
    lua_pop(lua, 1);

    lua_newtable(lua);
    const char* names[] = { "read8", "read16", "read32" };
    for (unsigned i = 0; i < 3; ++i) {
        lua_pushinteger(lua, 1U << i);
        lua_pushcclosure(lua, readMemory, 1);
        lua_setfield(lua, -2, names[i]);
    }
    method(lua, "currentFrame", frameNumber);
    lua_setglobal(lua, "emu");
    lua_newtable(lua);
    method(lua, "add", addFrame);
    lua_setglobal(lua, "callbacks");
    lua_newtable(lua);
    method(lua, "log", logLine);
    lua_setglobal(lua, "console");
    return 0;
}

static void start(struct mCore* core, const char* source, size_t size) {
    mAndroidDevStop();
    if (!size || size > LUA_MAX_SOURCE || !source) {
        snprintf(script.error, sizeof(script.error), "脚本为空或超过 32 KiB");
        return;
    }
    lua_State* lua = lua_newstate(allocate, NULL);
    if (!lua) {
        snprintf(script.error, sizeof(script.error), "无法启动 Lua");
        return;
    }
    script.state = lua;
    script.core = core;
    lua_pushcfunction(lua, registerApi);
    if (!run(lua)) return;
    if (luaL_loadbufferx(lua, source, size, "Android script", "t") != LUA_OK) {
        const char* message = lua_tostring(lua, -1);
        snprintf(script.error, sizeof(script.error), "%s", message ? message : "Script could not be loaded");
        stop();
        return;
    }
    run(lua);
}

void mAndroidDevFrame(void) {
    if (!script.state || script.frame == LUA_NOREF) return;
    lua_rawgeti(script.state, LUA_REGISTRYINDEX, script.frame);
    run(script.state);
}

static void inspect(struct mCore* core, uint32_t address, char* output, size_t capacity) {
    const bool gba = core->platform(core) == mPLATFORM_GBA;
    const char* const gbaRegs[] = { "r0", "r1", "r2", "r3", "r4", "r5", "r6", "r7",
        "r8", "r9", "r10", "r11", "r12", "sp", "lr", "pc", "cpsr" };
    const char* const gbRegs[] = { "af", "bc", "de", "hl", "sp", "pc" };
    const char* const* regs = gba ? gbaRegs : gbRegs;
    size_t count = gba ? sizeof(gbaRegs) / sizeof(*gbaRegs) : sizeof(gbRegs) / sizeof(*gbRegs);
    size_t used = snprintf(output, capacity, "%s · 第 %u 帧\n", gba ? "GBA" : "GB/GBC", core->frameCounter(core));
    for (size_t i = 0; i < count && used < capacity; ++i) {
        int32_t value;
        if (core->readRegister(core, regs[i], &value)) {
            used += snprintf(output+used, capacity-used, "%-4s %0*X%s", regs[i], gba ? 8 : 4,
                (unsigned) value, i % 2 ? "\n" : "   ");
        }
    }
    if (used >= capacity) return;
    used += snprintf(output+used, capacity-used, "\n\n内存（十六进制）\n");
    for (unsigned row = 0; row < 4 && used < capacity; ++row) {
        unsigned pos = address + row * 8;
        if (pos > limitFor(core)) break;
        used += snprintf(output+used, capacity-used, "%0*X:", gba ? 8 : 4, pos);
        for (unsigned j = 0; j < 8 && pos+j <= limitFor(core) && used < capacity; ++j)
            used += snprintf(output+used, capacity-used, " %02X", core->rawRead8(core,pos+j,-1) & 255);
        if (used < capacity) used += snprintf(output+used, capacity-used, "\n");
    }
}

void mAndroidDevCommand(struct mCore* core, enum mAndroidDevAction action, uint32_t address,
        const char* source, size_t sourceSize, char* output, size_t capacity) {
    if (action == ANDROID_DEV_INSPECT || action == ANDROID_DEV_STEP) {
        if (address > limitFor(core)) {
            snprintf(output, capacity, "地址超出当前核心范围");
            return;
        }
        if (action == ANDROID_DEV_STEP) core->step(core);
        inspect(core, address, output, capacity);
        return;
    }
    if (action == ANDROID_DEV_STOP) mAndroidDevStop();
    if (action == ANDROID_DEV_START) start(core, source, sourceSize);
    snprintf(output, capacity, "Lua %s\n%s%s%s", script.state ? "运行中" : "已停止",
        script.error[0] ? script.error : "", script.error[0] ? "\n" : "", script.log);
}
