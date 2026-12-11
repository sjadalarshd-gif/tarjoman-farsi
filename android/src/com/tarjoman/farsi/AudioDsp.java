package com.tarjoman.farsi;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;

/**
 * Shared PCM Audio DSP helpers:
 *  - Silence trimming + automatic peak normalization (Auto-Gain)
 *  - Hardware 32kbps AAC-LC .m4a compression (8x smaller uploads!)
 *  - 8kHz speech downsampler + RIFF/WAVE header fallback
 */
public class AudioDsp {

    public static byte[] trimAndNormalizePcm(byte[] pcm, int sampleRate) {
        int totalSamples = pcm.length / 2;
        if (totalSamples == 0) return pcm;

        short[] samples = new short[totalSamples];
        int maxAbs = 0;
        for (int i = 0; i < totalSamples; i++) {
            short s = (short) ((pcm[i * 2] & 0xFF) | (pcm[i * 2 + 1] << 8));
            samples[i] = s;
            int a = s < 0 ? -s : s;
            if (a > maxAbs) maxAbs = a;
        }
        if (maxAbs < 120) return new byte[0];

        int thresh = Math.max(120, maxAbs / 25);
        int start = 0;
        while (start < totalSamples && Math.abs((int) samples[start]) < thresh) start++;
        int end = totalSamples - 1;
        while (end > start && Math.abs((int) samples[end]) < thresh) end--;

        int pad = sampleRate / 4;
        start = Math.max(0, start - pad);
        end = Math.min(totalSamples - 1, end + pad);
        int len = Math.max(0, end - start + 1);
        if (len < 1600) return new byte[0];

        float gain = maxAbs < 24000 ? Math.min(10.0f, 26000.0f / (float) maxAbs) : 1.0f;
        byte[] out = new byte[len * 2];
        for (int i = 0; i < len; i++) {
            int v = Math.round(samples[start + i] * gain);
            if (v > 32767) v = 32767;
            else if (v < -32768) v = -32768;
            out[i * 2] = (byte) (v & 0xFF);
            out[i * 2 + 1] = (byte) ((v >> 8) & 0xFF);
        }
        return out;
    }

    public static boolean encodePcmToM4a(byte[] pcm, int sampleRate, File outFile) {
        MediaCodec codec = null;
        MediaMuxer muxer = null;
        boolean muxerStarted = false;
        try {
            MediaFormat format = MediaFormat.createAudioFormat("audio/mp4a-latm", sampleRate, 1);
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            format.setInteger(MediaFormat.KEY_BIT_RATE, 32000);
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);

            codec = MediaCodec.createEncoderByType("audio/mp4a-latm");
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();

            muxer = new MediaMuxer(outFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int trackIdx = -1;
            int offset = 0;
            long totalSamplesFed = 0;
            boolean inputDone = false;
            boolean outputDone = false;

            while (!outputDone) {
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(10000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        if (inBuf != null) {
                            inBuf.clear();
                            int rem = pcm.length - offset;
                            if (rem <= 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, (totalSamplesFed * 1000000L) / sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                int chunk = Math.min(inBuf.capacity(), rem);
                                chunk -= (chunk % 2);
                                inBuf.put(pcm, offset, chunk);
                                long pts = (totalSamplesFed * 1000000L) / sampleRate;
                                codec.queueInputBuffer(inIdx, 0, chunk, pts, 0);
                                offset += chunk;
                                totalSamplesFed += (chunk / 2);
                            }
                        }
                    }
                }

                int outIdx = codec.dequeueOutputBuffer(info, 10000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxerStarted) {
                        trackIdx = muxer.addTrack(codec.getOutputFormat());
                        muxer.start();
                        muxerStarted = true;
                    }
                } else if (outIdx >= 0) {
                    ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        info.size = 0;
                    }
                    if (info.size > 0 && muxerStarted && outBuf != null) {
                        outBuf.position(info.offset);
                        outBuf.limit(info.offset + info.size);
                        muxer.writeSampleData(trackIdx, outBuf, info);
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                }
            }
            return muxerStarted && outFile.exists() && outFile.length() > 800;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (codec != null) { codec.stop(); codec.release(); } } catch (Exception ignored) {}
            try { if (muxer != null) { if (muxerStarted) muxer.stop(); muxer.release(); } } catch (Exception ignored) {}
        }
    }

    public static byte[] downsampleHalf(byte[] pcm16k) {
        int samples16k = pcm16k.length / 2;
        int samples8k = samples16k / 2;
        byte[] out = new byte[samples8k * 2];
        for (int i = 0; i < samples8k; i++) {
            int s0 = (short) ((pcm16k[i * 4] & 0xFF) | (pcm16k[i * 4 + 1] << 8));
            int s1 = (short) ((pcm16k[i * 4 + 2] & 0xFF) | (pcm16k[i * 4 + 3] << 8));
            int avg = (s0 + s1) / 2;
            out[i * 2] = (byte) (avg & 0xFF);
            out[i * 2 + 1] = (byte) ((avg >> 8) & 0xFF);
        }
        return out;
    }

    public static byte[] wrapPcmAsWav(byte[] pcm, int sampleRate) {
        int totalDataLen = pcm.length + 36;
        int byteRate = sampleRate * 2;
        byte[] h = new byte[44];
        h[0]='R'; h[1]='I'; h[2]='F'; h[3]='F';
        h[4]=(byte)(totalDataLen & 0xff); h[5]=(byte)((totalDataLen>>8)&0xff);
        h[6]=(byte)((totalDataLen>>16)&0xff); h[7]=(byte)((totalDataLen>>24)&0xff);
        h[8]='W'; h[9]='A'; h[10]='V'; h[11]='E';
        h[12]='f'; h[13]='m'; h[14]='t'; h[15]=' ';
        h[16]=16; h[20]=1; h[22]=1;
        h[24]=(byte)(sampleRate&0xff); h[25]=(byte)((sampleRate>>8)&0xff);
        h[26]=(byte)((sampleRate>>16)&0xff); h[27]=(byte)((sampleRate>>24)&0xff);
        h[28]=(byte)(byteRate&0xff); h[29]=(byte)((byteRate>>8)&0xff);
        h[30]=(byte)((byteRate>>16)&0xff); h[31]=(byte)((byteRate>>24)&0xff);
        h[32]=2; h[34]=16;
        h[36]='d'; h[37]='a'; h[38]='t'; h[39]='a';
        h[40]=(byte)(pcm.length&0xff); h[41]=(byte)((pcm.length>>8)&0xff);
        h[42]=(byte)((pcm.length>>16)&0xff); h[43]=(byte)((pcm.length>>24)&0xff);
        byte[] wav = new byte[44 + pcm.length];
        System.arraycopy(h, 0, wav, 0, 44);
        System.arraycopy(pcm, 0, wav, 44, pcm.length);
        return wav;
    }

    /** Writes normalized PCM as 32kbps .m4a (preferred) or 8kHz .wav fallback; returns [file, mime]. */
    public static File writeCompactAudio(File cacheDir, String prefix, byte[] processedPcm, int sampleRate, String[] mimeOut) throws Exception {
        File outFile = new File(cacheDir, prefix + "_" + System.currentTimeMillis() + ".m4a");
        if (encodePcmToM4a(processedPcm, sampleRate, outFile)) {
            mimeOut[0] = "audio/mp4";
            return outFile;
        }
        try { outFile.delete(); } catch (Exception ignored) {}
        File wavFile = new File(cacheDir, prefix + "_" + System.currentTimeMillis() + ".wav");
        byte[] pcm8k = downsampleHalf(processedPcm);
        byte[] wav = wrapPcmAsWav(pcm8k, sampleRate / 2);
        FileOutputStream fos = new FileOutputStream(wavFile);
        fos.write(wav);
        fos.flush();
        fos.close();
        mimeOut[0] = "audio/wav";
        return wavFile;
    }
}
