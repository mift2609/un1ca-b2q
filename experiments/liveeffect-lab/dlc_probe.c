/* Copyright (c) 2026 Rezoss
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Isolated SNPE C-API container parser probe. No inference, DSP or SNAP calls.
 * Each invocation loads one library into its own short-lived shell process.
 */
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <sys/stat.h>

static void *required(void *library, const char *name) {
    void *symbol = dlsym(library, name);
    if (!symbol) { fprintf(stderr, "missing_symbol=%s\n", name); exit(3); }
    return symbol;
}

int main(int argc, char **argv) {
    if (argc < 3 || argc > 4 || (argc == 4 && strcmp(argv[3], "--cpu-build") && strcmp(argv[3], "--gpu-build"))) {
        fprintf(stderr, "Usage: dlc_probe LIBSNPE_ABSOLUTE_PATH MODEL_DLC [--cpu-build|--gpu-build]\n"); return 2;
    }
    setvbuf(stdout, NULL, _IONBF, 0);
    void *library = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
    if (!library) { fprintf(stderr, "dlopen_error=%s\n", dlerror()); return 3; }
    void *(*version_create)(void) = required(library, "Snpe_Util_GetLibraryVersion");
    const char *(*version_string)(void *) = required(library, "Snpe_DlVersion_ToString");
    void (*version_delete)(void *) = required(library, "Snpe_DlVersion_Delete");
    void *(*open_buffer)(const uint8_t *, size_t) = required(library, "Snpe_DlContainer_OpenBuffer");
    void (*container_delete)(void *) = required(library, "Snpe_DlContainer_Delete");
    const char *(*last_error)(void) = required(library, "Snpe_ErrorCode_GetLastErrorString");
    void *version = version_create();
    const char *version_text = version ? version_string(version) : NULL;
    printf("library=%s\nversion=%s\n", argv[1], version_text ? version_text : "unknown");
    if (version) version_delete(version);
    struct stat info;
    if (stat(argv[2], &info) || info.st_size < 16 || info.st_size > 256 * 1024 * 1024) {
        fprintf(stderr, "invalid_model_size\n"); return 4;
    }
    FILE *stream = fopen(argv[2], "rb");
    if (!stream) { perror("fopen"); return 4; }
    uint8_t *data = malloc((size_t)info.st_size);
    if (!data) { fclose(stream); return 4; }
    size_t bytes = fread(data, 1, (size_t)info.st_size, stream);
    fclose(stream);
    if (bytes != (size_t)info.st_size) { free(data); return 4; }
    printf("bytes=%zu\n", bytes);
    void *container = open_buffer(data, bytes);
    printf("container_open=%s\n", container ? "success" : "failed");
    if (!container) { const char *error = last_error(); printf("error=%s\n", error ? error : "unknown"); }
    int build_ok = 1;
    if (container && argc == 4) {
        /* No inference. Explicit CPU/GPU graph construction; no DSP cache use. */
        void *(*list_create)(void) = required(library, "Snpe_RuntimeList_Create");
        int (*list_add)(void *, int) = required(library, "Snpe_RuntimeList_Add");
        void (*list_delete)(void *) = required(library, "Snpe_RuntimeList_Delete");
        void *(*builder_create)(void *) = required(library, "Snpe_SNPEBuilder_Create");
        int (*set_order)(void *, void *) = required(library, "Snpe_SNPEBuilder_SetRuntimeProcessorOrder");
        void *(*build)(void *) = required(library, "Snpe_SNPEBuilder_Build");
        void (*builder_delete)(void *) = required(library, "Snpe_SNPEBuilder_Delete");
        void (*snpe_delete)(void *) = required(library, "Snpe_SNPE_Delete");
        void *order = list_create();
        void *builder = builder_create(container);
        build_ok = 0;
        if (order && builder) {
            int gpu = !strcmp(argv[3], "--gpu-build");
            int add_status = list_add(order, gpu ? 1 : 0); /* Qualcomm runtime enums. */
            int order_status = set_order(builder, order);
            printf("runtime_add=%d\nruntime_order=%d\n", add_status, order_status);
            if (!add_status && !order_status) {
                printf("%s_build=starting\n", gpu ? "gpu" : "cpu");
                void *network = build(builder);
                build_ok = network != NULL;
                printf("%s_build=%s\n", gpu ? "gpu" : "cpu", network ? "success" : "failed");
                if (!network) { const char *error = last_error(); printf("error=%s\n", error ? error : "unknown"); }
                if (network) snpe_delete(network);
            }
        }
        if (builder) builder_delete(builder);
        if (order) list_delete(order);
    }
    if (container) container_delete(container);
    free(data);
    /* Keep the library mapped until exit; no inference context was created. */
    return container ? (build_ok ? 0 : 6) : 5;
}
