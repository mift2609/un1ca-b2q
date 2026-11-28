// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
//
// libunica_mosey: LSPlant (LGPL-3.0) + Dobby (Apache-2.0) backend for
// io.mesalabs.unica.MoseyGmsHooks. Loaded only in com.google.android.gms and
// com.google.android.gms.persistent; never in com.google.android.gms.unstable.
#include <android/log.h>
#include <dobby.h>
#include <jni.h>
#include <sys/mman.h>
#include <unistd.h>

#include <memory>
#include <mutex>
#include <string_view>

#include "xdl_ext.h"

import lsplant;

#define LOG_TAG "UnicaMosey"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
bool g_init_ok = false;
std::once_flag g_init_once;

void MakeRwx(void* target) {
    const auto page = static_cast<uintptr_t>(sysconf(_SC_PAGESIZE));
    auto start = reinterpret_cast<uintptr_t>(target) & ~(page - 1);
    // Cover an instruction straddling the next page as well.
    ::mprotect(reinterpret_cast<void*>(start), page * 2, PROT_READ | PROT_WRITE | PROT_EXEC);
}

void* InlineHooker(void* target, void* hooker) {
    MakeRwx(target);
    void* origin = nullptr;
    return DobbyHook(target, hooker, &origin) == 0 ? origin : nullptr;
}

bool InlineUnhooker(void* func) { return DobbyDestroy(func) == 0; }

void Init(JNIEnv* env) {
    std::unique_ptr<void, decltype(&xdl_close)> art{xdl_open("libart.so", XDL_DEFAULT), xdl_close};
    if (!art) {
        LOGE("libart.so not found");
        return;
    }
    lsplant::InitInfo info{
        .inline_hooker = InlineHooker,
        .inline_unhooker = InlineUnhooker,
        .art_symbol_resolver =
            [&](std::string_view symbol) {
                return xdl_sym(art.get(), symbol.data(), nullptr)
                           ?: xdl_dsym(art.get(), symbol.data(), nullptr);
            },
        .art_symbol_prefix_resolver =
            [&](std::string_view symbol) {
                return xdl_sym(art.get(), symbol.data(), nullptr)
                           ?: xdl_dsym_prefix(art.get(), symbol.data(), nullptr);
            },
        .generated_class_name = "UnicaMoseyHooker",
        .generated_source_name = "UnicaMosey",
    };
    g_init_ok = lsplant::Init(env, info);
    LOGI("LSPlant init %s", g_init_ok ? "ok" : "FAILED");
}
}  // namespace

extern "C" JNIEXPORT jobject JNICALL Java_io_mesalabs_unica_MoseyGmsHooks_nativeHook(
        JNIEnv* env, jclass, jobject target, jobject hooker, jobject callback) {
    std::call_once(g_init_once, Init, env);
    if (!g_init_ok || target == nullptr || hooker == nullptr || callback == nullptr) return nullptr;
    return lsplant::Hook(env, target, hooker, callback);
}
