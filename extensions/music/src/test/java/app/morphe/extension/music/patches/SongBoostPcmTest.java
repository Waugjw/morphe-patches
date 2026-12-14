/* Copyright 2026 Morphe. See NOTICE for GPLv3 Section 7 terms. */
package app.morphe.extension.music.patches;

import android.media.AudioFormat;
import android.media.AudioTrack;
import org.junit.Test;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.io.ByteArrayOutputStream;
import static org.junit.Assert.*;

public class SongBoostPcmTest {
    static final class Track extends AudioTrack {
        final int encoding;
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int maximum = Integer.MAX_VALUE;
        int error;
        float volume;
        @Override public int getAudioSessionId() { return 117; }
        @Override public int setVolume(float v) { volume=v; return SUCCESS; }
        @SuppressWarnings("deprecation") Track(int encoding) { super(3, 48000, 12, 2, 2048, 1); this.encoding=encoding; }
        @Override public int getChannelCount() { return 2; }
        @Override public int getSampleRate() { return 48000; }
        @Override public int getAudioFormat() { return encoding; }
        @Override public int write(ByteBuffer source,int count,int mode) {
            if(error!=0)return error;
            int n=Math.min(Math.min(count,source.remaining()),maximum);
            for(int i=0;i<n;i++)bytes.write(source.get());
            return n;
        }
    }
    static ByteBuffer tone(int frames,float amplitude,boolean floating) {
        ByteBuffer b=ByteBuffer.allocateDirect(frames*2*(floating?4:2)).order(ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<frames;i++) {
            float v=amplitude*(float)Math.sin(2*Math.PI*1000*i/48000.0);
            if(floating){b.putFloat(v);b.putFloat(v*.8f);}
            else {b.putShort((short)Math.round(v*32767));b.putShort((short)Math.round(v*.8f*32767));}
        }
        b.flip();return b;
    }
    static void drain(SongBoostPcm boost,ByteBuffer input,float gain) {
        while(input.hasRemaining())assertTrue(boost.write(input,input.remaining(),AudioTrack.WRITE_NON_BLOCKING,gain)>0);
    }
    static double rms(byte[] bytes,boolean floating) {
        ByteBuffer b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        double sum=0;int n=0,frame=0;
        while(b.hasRemaining()) {
            float l=floating?b.getFloat():b.getShort()/32768f;
            if(floating)b.getFloat();else b.getShort();
            if(frame++>=48000/2){sum+=l*l;n++;}
        }
        return Math.sqrt(sum/n);
    }
    @Test public void actualPcmHasUsefulLowBoostAndUnchangedMaximum() {
        for(boolean floating:new boolean[]{false,true})for(int percent:new int[]{10,20,100}) {
            Track track=new Track(floating?AudioFormat.ENCODING_PCM_FLOAT:AudioFormat.ENCODING_PCM_16BIT);
            ByteBuffer input=tone(48000,.06f,floating);
            float gain=(float)Math.pow(10,SmartLoudnessPatch.songBoostDb(percent)/20);
            drain(new SongBoostPcm(track),input,gain);
            double measured=20*Math.log10(rms(track.bytes.toByteArray(),floating)/(.06/Math.sqrt(2)));
            assertEquals(SmartLoudnessPatch.songBoostDb(percent),measured,.015);
            assertEquals(input.limit(),input.position());
        }
    }
    @Test public void hotPcmIsPeakLimitedAndStereoImageIsPreserved() {
        Track track=new Track(AudioFormat.ENCODING_PCM_FLOAT);
        ByteBuffer input=tone(48000,.95f,true);
        drain(new SongBoostPcm(track),input,2);
        ByteBuffer out=ByteBuffer.wrap(track.bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
        while(out.hasRemaining()) {
            float l=out.getFloat(),r=out.getFloat();
            assertTrue(Math.abs(l)<=SongBoostPcm.CEILING+.000001f);
            assertEquals(l*.8f,r,.000001f);
        }
    }
    @Test public void shortAndZeroWritesNeverAmplifyTwiceOrChangeInputBytes() {
        ByteBuffer source=tone(12000,.2f,true);
        byte[] original=new byte[source.remaining()];source.get(original);source.rewind();
        Track partial=new Track(AudioFormat.ENCODING_PCM_FLOAT);
        partial.maximum=0;SongBoostPcm boost=new SongBoostPcm(partial);
        assertEquals(0,boost.write(source,source.remaining(),1,2));assertEquals(0,source.position());
        partial.maximum=104;drain(boost,source,2);
        Track full=new Track(AudioFormat.ENCODING_PCM_FLOAT);
        drain(new SongBoostPcm(full),tone(12000,.2f,true),2);
        assertArrayEquals(full.bytes.toByteArray(),partial.bytes.toByteArray());
        source.rewind();byte[] after=new byte[source.remaining()];source.get(after);assertArrayEquals(original,after);
    }
    @Test public void failedWriteKeepsPositionAndPendingAudio() {
        Track t=new Track(AudioFormat.ENCODING_PCM_16BIT);SongBoostPcm boost=new SongBoostPcm(t);ByteBuffer b=tone(4800,.1f,false);
        t.error=AudioTrack.ERROR_INVALID_OPERATION;assertEquals(t.error,boost.write(b,b.remaining(),1,2));assertEquals(0,b.position());
        t.error=0;drain(boost,b,2);
        Track reference=new Track(AudioFormat.ENCODING_PCM_16BIT);drain(new SongBoostPcm(reference),tone(4800,.1f,false),2);
        assertArrayEquals(reference.bytes.toByteArray(),t.bytes.toByteArray());
    }
    @Test public void flushDropsPendingAudioEvenWhenNativeBufferIsReused() {
        Track t=new Track(AudioFormat.ENCODING_PCM_FLOAT);SongBoostPcm boost=new SongBoostPcm(t);
        ByteBuffer b=tone(4800,.1f,true);t.maximum=0;boost.write(b,b.remaining(),1,2);
        boost.reset();b.clear();ByteBuffer fresh=tone(4800,.3f,true);b.put(fresh).flip();t.maximum=Integer.MAX_VALUE;drain(boost,b,2);
        Track reference=new Track(AudioFormat.ENCODING_PCM_FLOAT);drain(new SongBoostPcm(reference),tone(4800,.3f,true),2);
        assertArrayEquals(reference.bytes.toByteArray(),t.bytes.toByteArray());
    }
    @Test public void zeroBoostIsAnExactBypassAndRetainsByteOrder() {
        Track t=new Track(AudioFormat.ENCODING_PCM_FLOAT);SongBoostPcm boost=new SongBoostPcm(t);ByteBuffer b=tone(4800,.95f,true);
        byte[] expected=new byte[b.remaining()];b.get(expected).rewind();b.order(ByteOrder.BIG_ENDIAN);
        drain(boost,b,1);assertArrayEquals(expected,t.bytes.toByteArray());assertEquals(ByteOrder.BIG_ENDIAN,b.order());
    }
    @Test public void independentOutputsDoNotShareGainOrLimiterState() {
        Track a=new Track(AudioFormat.ENCODING_PCM_FLOAT),b=new Track(AudioFormat.ENCODING_PCM_FLOAT);
        SongBoostPcm one=new SongBoostPcm(a),two=new SongBoostPcm(b);
        drain(one,tone(48000,.95f,true),2);drain(two,tone(48000,.06f,true),2);
        assertEquals(.12/Math.sqrt(2),rms(b.bytes.toByteArray(),true),.00001);
    }
}
