// From LSPlant test/src/main/jni/xdl.h (LGPL-3.0): xDL plus prefix lookup.
#pragma once
#include "xdl.h"

#ifdef __cplusplus
extern "C" {
#endif

void *xdl_dsym_prefix(void *handle, const char *symbol, size_t *symbol_size);

#ifdef __cplusplus
}
#endif
