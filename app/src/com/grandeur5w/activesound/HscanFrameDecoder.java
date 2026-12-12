package com.grandeur5w.activesound;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Pure, bounded V039 hscan_mux stream framing candidate. No Android, socket,
 * OEM processor, thread creation, vehicle requests, or output operations.
 *
 * Call feed/gap/stats from one consumer worker. The socket reader must enqueue
 * bounded chunks independently (copied or borrowed until feed returns); Sink is invoked on that consumer worker,
 * never on an additional executor. A slow Sink must not stall the socket reader.
 * Normal MICOM functions below are not CAN IDs or verified physical signals.
 */
public final class HscanFrameDecoder {
    public static final int FRAME_SIZE = 264;
    public static final int PAYLOAD_SIZE = 255;
    public static final int BUFFER_CAP = 8192;
    public static final int MAX_CHUNK = 8192;

    public interface Sink { void onFrame(Frame frame); }
    /** Borrowed buffer: valid only during this synchronous callback; never retain it. */
    public interface BatchSink {void onBatch(int sender,int receiver,int type,int function,boolean canFd,boolean complete,int count,byte[] bytes,int offset,long arrivalNs);}
    public static HscanFrameDecoder forBatches(BatchSink sink){if(sink==null)throw new IllegalArgumentException("sink_required");return new HscanFrameDecoder(false,null,sink);}
    public static HscanFrameDecoder forCanFdBatches(BatchSink sink){if(sink==null)throw new IllegalArgumentException("sink_required");return new HscanFrameDecoder(true,null,sink);}


    public static final class Record {
        public final int index;
        public final int micomFunction;
        public final int length;
        private final byte[] payload;
        private Record(int index, int function, byte[] data) {
            this.index = index; this.micomFunction = function;
            this.length = data.length; this.payload = data;
        }
        public byte[] payloadBytes() { return payload.clone(); }
        public String payloadHex() { return hex(payload); }
    }

    public static final class Frame {
        public final long streamOffset;
        public final long firstByteArrivalNs;
        public final long completedArrivalNs;
        public final int sender, receiver, type, function;
        public final boolean canFdHypothesis;
        public final boolean variantRuntimeVerified = false;
        public final boolean physicalDecodeApplied = false;
        public final boolean checksumValid = true;
        public final String payloadKind;
        public final int declaredRecordCount;
        public final boolean completeBatch, tailAllZero;
        public final List<Record> records;
        public final String batchIssue;
        private final byte[] raw, payload, tail;

        private Frame(byte[] raw, long offset, long firstNs, long lastNs, boolean fd) {
            this.raw = raw; this.streamOffset = offset;
            this.firstByteArrivalNs = firstNs; this.completedArrivalNs = lastNs;
            this.sender = raw[1] & 255; this.receiver = raw[2] & 255;
            this.type = raw[3] & 255;
            this.function = ((raw[4] & 255) << 8) | (raw[5] & 255);
            this.canFdHypothesis = fd;
            this.payload = Arrays.copyOfRange(raw, 8, 263);
            ArrayList<Record> parsed = new ArrayList<Record>();
            String issue = null;
            int count = -1, at = 0;
            boolean complete = false;
            if ((payload[0] & 255) == 0xc7) {
                payloadKind = "all_c_candidate";
                count = (payload[1] & 255) | ((payload[2] & 255) << 8);
                at = 3;
                if (count >= 0x8000) issue = "negative_java_short_count";
                else if (count > (fd ? 63 : 84)) issue = "record_count_cap";
                else {
                    int width = fd ? 2 : 1;
                    for (int i = 0; i < count; i++) {
                        if (at + width + 1 > payload.length) {
                            issue = "truncated_record_header"; break;
                        }
                        int fn = payload[at++] & 255;
                        if (fd) fn = (fn << 8) | (payload[at++] & 255);
                        int length = payload[at++] & 255;
                        if (length < 1 || length > 8) {
                            issue = "length_outside_observed_oem_buffer"; break;
                        }
                        if (at + length > payload.length) {
                            issue = "truncated_record_payload"; break;
                        }
                        parsed.add(new Record(i, fn, Arrays.copyOfRange(payload, at, at + length)));
                        at += length;
                    }
                    complete = issue == null && parsed.size() == count;
                }
            } else {
                payloadKind = "other_payload_kept_raw";
            }
            this.declaredRecordCount = count; this.completeBatch = complete;
            this.batchIssue = issue;
            this.records = Collections.unmodifiableList(parsed);
            this.tail = Arrays.copyOfRange(payload, at, payload.length);
            boolean zero = true;
            for (byte b : tail) if (b != 0) { zero = false; break; }
            this.tailAllZero = zero;
        }
        public byte[] rawBytes() { return raw.clone(); }
        public byte[] payloadBytes() { return payload.clone(); }
        public byte[] tailBytes() { return tail.clone(); }
        public String rawHex() { return hex(raw); }
        public String payloadHex() { return hex(payload); }
        public String tailHex() { return hex(tail); }
    }

    public static final class Stats {
        public final long chunks, bytes, validatedFrames, hscanFrames, deliveredFrames, albumartSkipped;
        public final long checksumErrors, unknownSenders, unknownTypes, lengthErrors;
        public final long rejectedBytes, sofDiscardBytes, oversizeChunks, bufferOverflows;
        public final long gaps, gapDiscardBytes, malformedBatches, batchRecords, sinkFailures;
        public final int bufferedBytes;
        private Stats(HscanFrameDecoder d) {
            chunks = d.chunks; bytes = d.bytes; validatedFrames = d.validatedFrames;
            hscanFrames = d.hscanFrames;
            deliveredFrames = d.deliveredFrames; albumartSkipped = d.albumartSkipped;
            checksumErrors = d.checksumErrors; unknownSenders = d.unknownSenders;
            unknownTypes = d.unknownTypes; lengthErrors = d.lengthErrors;
            rejectedBytes = d.rejectedBytes; sofDiscardBytes = d.sofDiscardBytes;
            oversizeChunks = d.oversizeChunks; bufferOverflows = d.bufferOverflows;
            gaps = d.gaps; gapDiscardBytes = d.gapDiscardBytes;
            malformedBatches = d.malformedBatches; batchRecords = d.batchRecords;
            sinkFailures = d.sinkFailures; bufferedBytes = d.used;
        }
    }

    private final byte[] buffer = new byte[BUFFER_CAP];
    private final long[] arrivals = new long[BUFFER_CAP];
    private final boolean canFdHypothesis;
    private final Sink sink;private final BatchSink batchSink;
    private int used;
    private long streamOffset;
    private long chunks, bytes, validatedFrames, hscanFrames, deliveredFrames, albumartSkipped;
    private long checksumErrors, unknownSenders, unknownTypes, lengthErrors;
    private long rejectedBytes, sofDiscardBytes, oversizeChunks, bufferOverflows;
    private long gaps, gapDiscardBytes, malformedBatches, batchRecords, sinkFailures;

    public HscanFrameDecoder(Sink sink) { this(false, sink); }
    public HscanFrameDecoder(boolean canFdHypothesis, Sink sink) {
        if (sink == null) throw new IllegalArgumentException("sink_required");
        this.canFdHypothesis = canFdHypothesis; this.sink = sink;this.batchSink=null;
    }
    private HscanFrameDecoder(boolean fd,Sink sink,BatchSink batch){canFdHypothesis=fd;this.sink=sink;batchSink=batch;}
    /** Two-pass validation: an invalid final record cannot publish an earlier pedal/gear. */
    private void deliverBatch(){
        int count=-1,parsed=0,at=11;boolean complete=false,malformed=false;
        if((buffer[8]&255)==0xc7){count=(buffer[9]&255)|((buffer[10]&255)<<8);
            if(count>=0x8000||count>(canFdHypothesis?63:84))malformed=true;
            else{int width=canFdHypothesis?2:1;for(int n=0;n<count;n++){
                if(at+width+1>263){malformed=true;break;}at+=width;int length=buffer[at++]&255;
                if(length<1||length>8||at+length>263){malformed=true;break;}at+=length;parsed++;
            }complete=!malformed&&parsed==count;}
        }
        if(malformed)malformedBatches++;batchRecords+=parsed;hscanFrames++;
        try{batchSink.onBatch(buffer[1]&255,buffer[2]&255,buffer[3]&255,((buffer[4]&255)<<8)|(buffer[5]&255),canFdHypothesis,complete,count,buffer,8,arrivals[263]);deliveredFrames++;}
        catch(RuntimeException failure){sinkFailures++;}
    }

    /** Returns false for a rejected oversize/overflow chunk; original chunk
     * preservation and connection close policy belong to the caller. */
    public boolean feed(byte[] data, int offset, int length, long arrivalNs) {
        if (data == null || offset < 0 || length < 0 || offset > data.length - length)
            throw new IllegalArgumentException("chunk_range");
        chunks++; bytes += length;
        if (length > MAX_CHUNK) {
            oversizeChunks++; rejectChunkAndReset(length); return false;
        }
        if (used > BUFFER_CAP - length) {
            bufferOverflows++; rejectChunkAndReset(length); return false;
        }
        System.arraycopy(data, offset, buffer, used, length);
        Arrays.fill(arrivals, used, used + length, arrivalNs);
        used += length;
        while (used > 0) {
            if ((buffer[0] & 255) != 0xff) {
                int at = 1;
                while (at < used && (buffer[at] & 255) != 0xff) at++;
                sofDiscardBytes += at; rejectedBytes += at; discard(at); continue;
            }
            if (used < FRAME_SIZE) break;
            int sender = buffer[1] & 255, type = buffer[3] & 255;
            boolean rejected = false;
            if (sender != 0x0b && sender != 3) { unknownSenders++; rejected = true; }
            else if (type != 0 && type != 1 && type != 0x80) { unknownTypes++; rejected = true; }
            else if ((buffer[6] & 255) != 1 || buffer[7] != 0) {
                lengthErrors++; rejected = true;
            } else if (xor8(buffer, 0, FRAME_SIZE - 1) != (buffer[263] & 255)) {
                checksumErrors++; rejected = true;
            }
            if (rejected) { rejectedBytes++; discard(1); continue; }
            validatedFrames++;
            if (sender == 3) { albumartSkipped++; discard(FRAME_SIZE); continue; }
            if(batchSink!=null){deliverBatch();discard(FRAME_SIZE);continue;}
            Frame frame = new Frame(Arrays.copyOf(buffer, FRAME_SIZE), streamOffset,
                                    arrivals[0], arrivals[263], canFdHypothesis);
            discard(FRAME_SIZE);
            if (frame.batchIssue != null) malformedBatches++;
            batchRecords += frame.records.size();
            hscanFrames++;
            try { sink.onFrame(frame); deliveredFrames++; }
            catch (RuntimeException failure) { sinkFailures++; }
        }
        return true;
    }

    /** Call on disconnect, explicit chunk loss, or connection identity change.
     * Never joins bytes across that boundary. Cumulative statistics remain. */
    public void gap() {
        gaps++; gapDiscardBytes += used; rejectedBytes += used;
        streamOffset += used; used = 0;
    }
    public Stats stats() { return new Stats(this); }

    private void rejectChunkAndReset(int length) {
        rejectedBytes += used + (long) length;
        streamOffset += used + (long) length;
        gapDiscardBytes += used; used = 0;
    }
    private void discard(int count) {
        int left = used - count;
        if (left > 0) {
            System.arraycopy(buffer, count, buffer, 0, left);
            System.arraycopy(arrivals, count, arrivals, 0, left);
        }
        used = left; streamOffset += count;
    }
    public static int xor8(byte[] data, int offset, int length) {
        int result = 0;
        for (int i = offset; i < offset + length; i++) result ^= data[i] & 255;
        return result;
    }
    private static String hex(byte[] data) {
        final char[] chars = "0123456789abcdef".toCharArray();
        char[] result = new char[data.length * 2];
        for (int i = 0; i < data.length; i++) {
            result[i * 2] = chars[(data[i] >>> 4) & 15];
            result[i * 2 + 1] = chars[data[i] & 15];
        }
        return new String(result);
    }
}
