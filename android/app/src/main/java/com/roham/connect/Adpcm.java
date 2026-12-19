package com.roham.connect;

import java.nio.ByteBuffer;

public final class Adpcm {
    private static final int[] INDEX_TABLE = {-1, -1, -1, -1, 2, 4, 6, 8};
    private static final int[] STEP_TABLE = {
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31,
            34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143,
            157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658,
            724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024,
            3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
            15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
    };

    public static final int RATE_8K = 1;
    public static final int RATE_16K = 2;
    public static final int FRAME_SAMPLES_16K = 480;
    public static final int FRAME_SAMPLES_8K = 240;

    private Adpcm() {}

    public static final class State {
        public int predictor;
        public int stepIndex;

        public State() {}

        public State(int predictor, int stepIndex) {
            this.predictor = predictor;
            this.stepIndex = stepIndex;
        }
    }

    public static final class Decoded {
        public final short[] samples;
        public final int rateCode;
        public final int sequence;
        public final long timestamp;
        public final State state;

        Decoded(short[] samples, int rateCode, int sequence, long timestamp, State state) {
            this.samples = samples;
            this.rateCode = rateCode;
            this.sequence = sequence;
            this.timestamp = timestamp;
            this.state = state;
        }
    }

    public static byte[] encodePacket(short[] samples, int rateCode, State state, int sequence, long timestamp) {
        int payloadBytes = (samples.length + 1) / 2;
        byte[] packet = new byte[13 + payloadBytes];
        packet[0] = (byte) 0xA1;
        packet[1] = 0x01;
        packet[2] = (byte) rateCode;
        FrameCodec.putShortBE(packet, 3, sequence & 0xFFFF);
        FrameCodec.putIntBE(packet, 5, (int) (timestamp & 0xFFFFFFFFL));
        FrameCodec.putShortBE(packet, 9, state.predictor & 0xFFFF);
        FrameCodec.putShortBE(packet, 11, state.stepIndex & 0xFFFF);

        int output = 13;
        int accumulator = 0;
        boolean waitingForHigh = false;
        for (short sample : samples) {
            int step = STEP_TABLE[Math.max(0, Math.min(STEP_TABLE.length - 1, state.stepIndex))];
            int diff = sample - state.predictor;
            boolean negative = diff < 0;
            if (negative) diff = -diff;
            int delta = step >> 3;
            int code = 0;
            if (diff >= step) {
                code |= 4;
                diff -= step;
                delta += step;
            }
            if (diff >= (step >> 1)) {
                code |= 2;
                diff -= step >> 1;
                delta += step >> 1;
            }
            if (diff >= (step >> 2)) {
                code |= 1;
                diff -= step >> 2;
                delta += step >> 2;
            }
            if (negative) {
                code |= 8;
                state.predictor = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, state.predictor - delta));
            } else {
                state.predictor = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, state.predictor + delta));
            }
            state.stepIndex = Math.max(0, Math.min(STEP_TABLE.length - 1, state.stepIndex + INDEX_TABLE[code & 7]));
            if (!waitingForHigh) {
                accumulator = code & 0x0F;
                waitingForHigh = true;
            } else {
                accumulator |= (code & 0x0F) << 4;
                packet[output++] = (byte) accumulator;
                accumulator = 0;
                waitingForHigh = false;
            }
        }
        if (waitingForHigh) {
            packet[output] = (byte) accumulator;
        }
        return packet;
    }

    public static Decoded decodePacket(byte[] packet) {
        if (packet == null || packet.length < 13 || (packet[0] & 0xFF) != 0xA1 || packet[1] != 0x01) {
            return null;
        }
        int rateCode = packet[2] & 0xFF;
        int sequence = FrameCodec.getShortBE(packet, 3);
        long timestamp = FrameCodec.getIntBE(new byte[]{packet[5], packet[6], packet[7], packet[8]}) & 0xFFFFFFFFL;
        int predictor = (short) FrameCodec.getShortBE(packet, 9);
        int stepIndex = FrameCodec.getShortBE(packet, 11);
        State state = new State(predictor, Math.min(STEP_TABLE.length - 1, Math.max(0, stepIndex)));
        int payloadBytes = packet.length - 13;
        short[] samples = new short[payloadBytes * 2];
        int out = 0;
        for (int index = 13; index < packet.length; index++) {
            int value = packet[index] & 0xFF;
            samples[out++] = decodeCode(value & 0x0F, state);
            samples[out++] = decodeCode((value >> 4) & 0x0F, state);
        }
        return new Decoded(samples, rateCode, sequence, timestamp, state);
    }

    private static short decodeCode(int code, State state) {
        int step = STEP_TABLE[Math.max(0, Math.min(STEP_TABLE.length - 1, state.stepIndex))];
        int delta = step >> 3;
        if ((code & 4) != 0) delta += step;
        if ((code & 2) != 0) delta += step >> 1;
        if ((code & 1) != 0) delta += step >> 2;
        int predictor = state.predictor + (((code & 8) != 0) ? -delta : delta);
        predictor = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, predictor));
        state.predictor = predictor;
        state.stepIndex = Math.max(0, Math.min(STEP_TABLE.length - 1, state.stepIndex + INDEX_TABLE[code & 7]));
        return (short) predictor;
    }

    public static short[] resample(short[] samples, int sourceRate, int targetRate) {
        if (samples == null || samples.length == 0 || sourceRate <= 0 || targetRate <= 0 || sourceRate == targetRate) {
            return samples == null ? new short[0] : samples;
        }
        double ratio = (double) targetRate / (double) sourceRate;
        int outputCount = Math.max(1, (int) Math.round(samples.length * ratio));
        short[] output = new short[outputCount];
        for (int index = 0; index < outputCount; index++) {
            double position = index / ratio;
            int lower = (int) Math.floor(position);
            int upper = Math.min(lower + 1, samples.length - 1);
            double fraction = position - lower;
            double value = samples[lower] * (1.0 - fraction) + samples[upper] * fraction;
            output[index] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(value)));
        }
        return output;
    }

    public static byte[] pcm16ToBytesLe(short[] samples) {
        ByteBuffer buffer = ByteBuffer.allocate(samples.length * 2);
        for (short sample : samples) {
            buffer.put((byte) (sample & 0xFF));
            buffer.put((byte) ((sample >> 8) & 0xFF));
        }
        return buffer.array();
    }

    public static short[] bytesLeToPcm16(byte[] bytes, int length) {
        int count = length / 2;
        short[] samples = new short[count];
        for (int index = 0; index < count; index++) {
            int lo = bytes[index * 2] & 0xFF;
            int hi = bytes[index * 2 + 1] & 0xFF;
            samples[index] = (short) ((hi << 8) | lo);
        }
        return samples;
    }
}
