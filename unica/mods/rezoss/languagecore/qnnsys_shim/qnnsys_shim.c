// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 ssch71
//
// libQnnSystem.so shim for Samsung Language Core on QNN 2.52.
//
// libsnap_qnn.so in Language Core 2.0.00.4 is built against QNN 2.22: its
// copyMetadataToGraphsInfo() only understands QnnSystemContext_BinaryInfo V1/V2
// with GraphInfo V1 entries (48-byte stride), while the 2.52 libQnnSystem.so
// reports a context binary as BinaryInfo V3 with GraphInfo V3 entries
// ("Unrecognized system context binary info version", then a null deref).
// This shim loads the real library (libQnnSysRl.so), forwards everything and
// rewrites the getBinaryInfo/getMetaData answers into BinaryInfo V2 + GraphInfo
// V1 + Qnn_Tensor V1 (V1 is a prefix of V2 and Qnn_Tensor_t is 144 bytes in
// both SDKs), which is what the 2.22 client walks.
#include "QNN/System/QnnSystemInterface.h"

typedef unsigned long size_t_;
void* dlopen(const char*, int);
void* dlsym(void*, const char*);
void* calloc(size_t_, size_t_);
void* memcpy(void*, const void*, size_t_);
int __android_log_print(int, const char*, const char*, ...);
#define RTLD_NOW 2
#define TAG "RezossQnnSys"

typedef Qnn_ErrorHandle_t (*GetProvidersFn)(const QnnSystemInterface_t***, uint32_t*);

static QnnSystemContext_GetBinaryInfoFn_t real_get_binary_info;
static QnnSystemContext_GetMetaDataFn_t real_get_metadata;

static Qnn_Tensor_t* tensors_v1(const Qnn_Tensor_t* src, uint32_t n) {
  if (!src || !n) return (Qnn_Tensor_t*)src;
  Qnn_Tensor_t* t = calloc(n, sizeof(Qnn_Tensor_t));
  if (!t) return 0;
  for (uint32_t i = 0; i < n; i++) {
    t[i].version = QNN_TENSOR_VERSION_1;
    // v1 and v2 share the leading fields; take them from whichever is set.
    memcpy(&t[i].v1, &src[i].v1, sizeof(Qnn_TensorV1_t));
  }
  return t;
}

static const QnnSystemContext_BinaryInfo_t* to_v2(const QnnSystemContext_BinaryInfo_t* in) {
  if (!in || in->version != QNN_SYSTEM_CONTEXT_BINARY_INFO_VERSION_3) return in;
  const QnnSystemContext_BinaryInfoV3_t* s = &in->contextBinaryInfoV3;
  QnnSystemContext_BinaryInfo_t* o = calloc(1, sizeof(*o));
  if (!o) return in;
  QnnSystemContext_BinaryInfoV2_t* d = &o->contextBinaryInfoV2;
  o->version = QNN_SYSTEM_CONTEXT_BINARY_INFO_VERSION_2;
  d->backendId = s->backendId;
  d->buildId = s->buildId;
  d->coreApiVersion = s->coreApiVersion;
  d->backendApiVersion = s->backendApiVersion;
  d->socVersion = s->socVersion;
  d->contextBlobVersion = s->contextBlobVersion;
  d->contextBlobSize = s->contextBlobSize;
  d->numContextTensors = s->numContextTensors;
  d->contextTensors = tensors_v1(s->contextTensors, s->numContextTensors);
  d->platformInfo = s->platformInfo;
  d->numGraphs = s->numGraphs;
  // 2.22 GraphInfo_t = { version; GraphInfoV1_t } = 48 bytes.
  struct g22 { uint32_t version; QnnSystemContext_GraphInfoV1_t v1; };
  struct g22* g = calloc(s->numGraphs ? s->numGraphs : 1, sizeof(struct g22));
  if (!g) return in;
  for (uint32_t i = 0; i < s->numGraphs; i++) {
    const QnnSystemContext_GraphInfo_t* sg = &s->graphs[i];
    // V1, V2 and V3 graph infos share the leading name/inputs/outputs fields.
    const QnnSystemContext_GraphInfoV1_t* v = &sg->graphInfoV1;
    g[i].version = QNN_SYSTEM_CONTEXT_GRAPH_INFO_VERSION_1;
    g[i].v1.graphName = v->graphName;
    g[i].v1.numGraphInputs = v->numGraphInputs;
    g[i].v1.graphInputs = tensors_v1(v->graphInputs, v->numGraphInputs);
    g[i].v1.numGraphOutputs = v->numGraphOutputs;
    g[i].v1.graphOutputs = tensors_v1(v->graphOutputs, v->numGraphOutputs);
  }
  d->graphs = (QnnSystemContext_GraphInfo_t*)g;
  __android_log_print(4, TAG, "BinaryInfo V3 -> V2 (%u graphs)", s->numGraphs);
  return o;
}

static Qnn_ErrorHandle_t get_binary_info(QnnSystemContext_Handle_t h, void* buf, uint64_t size,
                                         const QnnSystemContext_BinaryInfo_t** info,
                                         Qnn_ContextBinarySize_t* infoSize) {
  Qnn_ErrorHandle_t r = real_get_binary_info(h, buf, size, info, infoSize);
  if (r == QNN_SUCCESS && info) *info = to_v2(*info);
  return r;
}

static Qnn_ErrorHandle_t get_metadata(QnnSystemContext_Handle_t h, const void* buf, uint64_t size,
                                      const QnnSystemContext_BinaryInfo_t** info) {
  Qnn_ErrorHandle_t r = real_get_metadata(h, buf, size, info);
  if (r == QNN_SUCCESS && info) *info = to_v2(*info);
  return r;
}

__attribute__((visibility("default")))
Qnn_ErrorHandle_t QnnSystemInterface_getProviders(const QnnSystemInterface_t*** list, uint32_t* num) {
  static const QnnSystemInterface_t** out;
  static uint32_t n;
  if (!out) {
    void* lib = dlopen("libQnnSysRl.so", RTLD_NOW);
    GetProvidersFn real = lib ? (GetProvidersFn)dlsym(lib, "QnnSystemInterface_getProviders") : 0;
    if (!real) {
      __android_log_print(6, TAG, "cannot load libQnnSysRl.so");
      return QNN_SYSTEM_INTERFACE_ERROR_NOT_SUPPORTED;
    }
    const QnnSystemInterface_t** in;
    Qnn_ErrorHandle_t r = real(&in, &n);
    if (r != QNN_SUCCESS) return r;
    QnnSystemInterface_t* p = calloc(n, sizeof(QnnSystemInterface_t));
    out = calloc(n, sizeof(*out));
    if (!p || !out) return QNN_SYSTEM_INTERFACE_ERROR_NOT_SUPPORTED;
    for (uint32_t i = 0; i < n; i++) {
      memcpy(&p[i], in[i], sizeof(QnnSystemInterface_t));
      QNN_SYSTEM_INTERFACE_VER_TYPE* t = &p[i].QNN_SYSTEM_INTERFACE_VER_NAME;
      if (!real_get_binary_info) real_get_binary_info = t->systemContextGetBinaryInfo;
      if (!real_get_metadata) real_get_metadata = t->systemContextGetMetaData;
      if (t->systemContextGetBinaryInfo) t->systemContextGetBinaryInfo = get_binary_info;
      if (t->systemContextGetMetaData) t->systemContextGetMetaData = get_metadata;
      out[i] = &p[i];
    }
  }
  *list = out;
  *num = n;
  return QNN_SUCCESS;
}
