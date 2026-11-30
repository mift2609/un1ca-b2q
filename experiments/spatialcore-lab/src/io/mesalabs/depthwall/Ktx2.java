// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.depthwall;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Minimal KTX2 writer: one mip level, one face, N array layers of VK_FORMAT_R16G16B16A16_SFLOAT,
 * no supercompression. Layers are stored contiguously so libktx GetImageOffset(0, layer, 0)
 * returns layer * layerBytes from the level start.
 */
final class Ktx2 {
    static final int VK_FORMAT_R16G16B16A16_SFLOAT = 97;
    private static final byte[] ID = {(byte) 0xAB, 'K', 'T', 'X', ' ', '2', '0', (byte) 0xBB, '\r', '\n', 0x1A, '\n'};

    private Ktx2() {}

    /** layers[i] holds width*height*4 half floats (RGBA16F) for layer i. */
    static byte[] rgba16fArray(int width, int height, short[][] layers) {
        int layerCount = layers.length;
        int layerBytes = width * height * 8;
        // Header 48 + index 32 + level index 24 = 104. DFD follows.
        int dfdOffset = 104;
        int samples = 4;
        int blockSize = 24 + 16 * samples;           // basic descriptor block
        int dfdLength = 4 + blockSize;                // dfdTotalSize word + block
        int dataOffset = align(dfdOffset + dfdLength, 8);
        long levelBytes = (long) layerBytes * layerCount;
        ByteBuffer b = ByteBuffer.allocate((int) (dataOffset + levelBytes)).order(ByteOrder.LITTLE_ENDIAN);
        b.put(ID);
        b.putInt(VK_FORMAT_R16G16B16A16_SFLOAT);
        b.putInt(2);              // typeSize
        b.putInt(width);
        b.putInt(height);
        b.putInt(0);              // pixelDepth
        b.putInt(layerCount);
        b.putInt(1);              // faceCount
        b.putInt(1);              // levelCount
        b.putInt(0);              // supercompressionScheme
        b.putInt(dfdOffset);
        b.putInt(dfdLength);
        b.putInt(0);              // kvdByteOffset
        b.putInt(0);              // kvdByteLength
        b.putLong(0);             // sgdByteOffset
        b.putLong(0);             // sgdByteLength
        b.putLong(dataOffset);    // level 0 byteOffset
        b.putLong(levelBytes);    // byteLength
        b.putLong(levelBytes);    // uncompressedByteLength
        // DFD
        b.putInt(dfdLength);
        b.putInt(0);                                  // vendorId 0 (Khronos), descriptorType 0
        b.putInt(2 | (blockSize << 16));              // versionNumber 2, descriptorBlockSize
        b.putInt(1 | (1 << 8) | (1 << 16));           // colorModel RGBSDA, primaries BT709, transfer LINEAR, flags 0
        b.putInt(0);                                  // texelBlockDimension 1x1x1x1 (stored minus one)
        b.putInt(8);                                  // bytesPlane0 = 8
        b.putInt(0);                                  // bytesPlane4..7
        int[] channels = {0, 1, 2, 15};               // R, G, B, A
        for (int i = 0; i < samples; i++) {
            // bitOffset | (bitLength-1)<<16 | (channelType | FLOAT | SIGNED)<<24
            b.putInt((i * 16) | (15 << 16) | ((channels[i] | 0x80 | 0x40) << 24));
            b.putInt(0);                              // samplePosition0..3
            b.putInt(0xBF800000);                     // sampleLower  = -1.0f
            b.putInt(0x3F800000);                     // sampleUpper  =  1.0f
        }
        while (b.position() < dataOffset) b.put((byte) 0);
        for (short[] layer : layers) {
            if (layer.length != width * height * 4) throw new IllegalArgumentException("layer size");
            for (short v : layer) b.putShort(v);
        }
        return b.array();
    }

    private static int align(int v, int a) { return (v + a - 1) / a * a; }

    /** IEEE 754 binary16 from float (round to nearest even, handles inf/nan/subnormals). */
    static short half(float f) {
        int bits = Float.floatToRawIntBits(f);
        int sign = (bits >>> 16) & 0x8000;
        int val = (bits & 0x7fffffff) + 0x1000;      // rounding
        if (val >= 0x47800000) {
            if ((bits & 0x7fffffff) >= 0x47800000) {
                if (val < 0x7f800000) return (short) (sign | 0x7c00);
                return (short) (sign | 0x7c00 | ((bits & 0x007fffff) >>> 13));
            }
            return (short) (sign | 0x7bff);
        }
        if (val >= 0x38800000) return (short) (sign | ((val - 0x38000000) >>> 13));
        if (val < 0x33000000) return (short) sign;
        val = (bits & 0x7fffffff) >>> 23;
        return (short) (sign | ((((bits & 0x7fffff) | 0x800000) + (0x800000 >>> (val - 102))) >>> (126 - val)));
    }
}
