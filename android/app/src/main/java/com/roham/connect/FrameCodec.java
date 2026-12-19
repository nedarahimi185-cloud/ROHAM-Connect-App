package com.roham.connect;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

public final class FrameCodec {
    private FrameCodec() {}

    public static final class Fragmenter {
        private int transferId = 0;

        public List<byte[]> fragments(byte[] payload, int chunkSize) {
            int size = Math.max(1, chunkSize);
            int total = payload.length == 0 ? 1 : (payload.length + size - 1) / size;
            transferId = (transferId + 1) & 0xFFFF;
            List<byte[]> result = new ArrayList<>(total);
            int offset = 0;
            int index = 0;
            while (offset < payload.length || (payload.length == 0 && index == 0)) {
                int end = Math.min(payload.length, offset + size);
                byte[] chunk = new byte[4 + Math.max(0, end - offset)];
                chunk[0] = (byte) 0xA7;
                int flags = 0;
                if (index == 0) flags |= 0x01;
                if (index == total - 1) flags |= 0x02;
                chunk[1] = (byte) flags;
                chunk[2] = (byte) ((transferId >> 8) & 0xFF);
                chunk[3] = (byte) (transferId & 0xFF);
                if (end > offset) {
                    System.arraycopy(payload, offset, chunk, 4, end - offset);
                }
                result.add(chunk);
                offset = end;
                index++;
                if (payload.length == 0) break;
            }
            return result;
        }
    }

    public static final class Reassembler {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private int transferId = -1;
        private boolean active = false;

        public void reset() {
            buffer.reset();
            transferId = -1;
            active = false;
        }

        public byte[] add(byte[] chunk) {
            if (chunk == null || chunk.length < 4 || (chunk[0] & 0xFF) != 0xA7) {
                return null;
            }
            int flags = chunk[1] & 0xFF;
            int id = ((chunk[2] & 0xFF) << 8) | (chunk[3] & 0xFF);
            boolean first = (flags & 0x01) != 0;
            boolean last = (flags & 0x02) != 0;
            if (first) {
                buffer.reset();
                transferId = id;
                active = true;
                buffer.write(chunk, 4, chunk.length - 4);
            } else {
                if (!active || transferId != id) {
                    return null;
                }
                buffer.write(chunk, 4, chunk.length - 4);
            }
            if (last) {
                byte[] completed = buffer.toByteArray();
                buffer.reset();
                transferId = -1;
                active = false;
                return completed;
            }
            return null;
        }
    }

    public static int getIntBE(byte[] data) {
        return ((data[0] & 0xFF) << 24) |
                ((data[1] & 0xFF) << 16) |
                ((data[2] & 0xFF) << 8) |
                (data[3] & 0xFF);
    }

    public static byte[] intToBE(int value) {
        return new byte[]{
                (byte) ((value >> 24) & 0xFF),
                (byte) ((value >> 16) & 0xFF),
                (byte) ((value >> 8) & 0xFF),
                (byte) (value & 0xFF)
        };
    }

    public static int getShortBE(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    public static void putShortBE(byte[] data, int offset, int value) {
        data[offset] = (byte) ((value >> 8) & 0xFF);
        data[offset + 1] = (byte) (value & 0xFF);
    }

    public static void putIntBE(byte[] data, int offset, int value) {
        data[offset] = (byte) ((value >> 24) & 0xFF);
        data[offset + 1] = (byte) ((value >> 16) & 0xFF);
        data[offset + 2] = (byte) ((value >> 8) & 0xFF);
        data[offset + 3] = (byte) (value & 0xFF);
    }
}
