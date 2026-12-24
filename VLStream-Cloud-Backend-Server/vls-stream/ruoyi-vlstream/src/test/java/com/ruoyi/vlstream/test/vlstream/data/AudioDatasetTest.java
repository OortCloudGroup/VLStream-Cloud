package com.ruoyi.vlstream.test.vlstream.data;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.*;
import com.ruoyi.vlstream.test.vlstream.enums.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.ruoyi.vlstream.test.vlstream.service.IVlsAnnotationInstanceService;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

@Tag("dev")
class AudioDatasetTest {
    private final SampleMediaInspector inspector = new SampleMediaInspector();
    private final ObjectMapper json = new ObjectMapper();

    @Test void wavSkipsOddChunkAndRejectsTruncation() {
        ByteBuffer wav = ByteBuffer.allocate(16054).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes()).putInt(16046).put("WAVEJUNK".getBytes()).putInt(1).putShort((short) 0);
        wav.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1).putInt(8000).putInt(16000)
            .putShort((short) 2).putShort((short) 16).put("data".getBytes()).putInt(16000);
        SampleMediaInspector.Inspection result = inspector.inspect("voice.WAV", wav.array());
        assertEquals(1000L, result.getDurationMs().longValue());
        assertEquals(8000, result.getSampleRate().intValue());
        assertEquals(1, result.getChannels().intValue());
        assertEquals("", result.getIssues());
        assertThrows(ServiceException.class, () -> inspector.inspect("voice.wav", Arrays.copyOf(wav.array(), 54)));
        assertThrows(ServiceException.class, () -> inspector.inspect("voice.mp3", wav.array()));
    }

    @Test void flacReadsPackedStreamInfo() {
        ByteBuffer flac = ByteBuffer.allocate(42).putInt(0x664c6143).putInt(0x80000022);
        flac.putLong(18, (44100L << 44) | (1L << 41) | 88200L);
        SampleMediaInspector.Inspection result = inspector.inspect("voice.flac", flac.array());
        assertEquals(2000L, result.getDurationMs().longValue());
        assertEquals(44100, result.getSampleRate().intValue());
        assertEquals(2, result.getChannels().intValue());
        flac.put(7, (byte) 33);
        assertThrows(ServiceException.class, () -> inspector.inspect("voice.flac", flac.array()));
    }

    @Test void compressedContainersRequireValidHeadersAndPayload() {
        byte[] mp3 = ByteBuffer.allocate(14).putInt(0x49443304).putInt(10, 0xfffb9000).array();
        assertEquals("audio/mpeg", inspector.inspect("a.mp3", mp3).getContentType());
        assertEquals("audio", inspector.inspect("a.mp3", Arrays.copyOfRange(mp3, 10, 14)).getMediaType());
        byte[] ogg = ByteBuffer.allocate(29).putInt(0x4f676753).put(26, (byte) 1).put(27, (byte) 1).array();
        assertEquals("audio/ogg", inspector.inspect("a.ogg", ogg).getContentType());
        byte[] webm = ByteBuffer.allocate(20).putInt(0x1a45dfa3).put("webm".getBytes()).array();
        assertEquals("audio/webm", inspector.inspect("a.webm", webm).getContentType());
        ByteBuffer mp4 = ByteBuffer.allocate(53).putInt(16).put("ftyp".getBytes()).putLong(0)
            .putInt(9).put("mdat".getBytes()).put((byte) 1).putInt(28).put("moov".getBytes())
            .putInt(20).put("hdlr".getBytes()).putLong(0).put("soun".getBytes());
        assertEquals("audio/mp4", inspector.inspect("a.m4a", mp4.array()).getContentType());
        mp4.putInt(49, 0x76696465);
        assertThrows(ServiceException.class, () -> inspector.inspect("a.m4a", mp4.array()));
        for (String ext : Arrays.asList("mp3", "flac", "webm", "ogg", "wav", "m4a"))
            assertThrows(ServiceException.class, () -> inspector.inspect("a." + ext, new byte[3]));
    }

    @Test void timedTextAndLabelRoundTrip() throws Exception {
        SmartAnnotationRequests.Box box = new SmartAnnotationRequests.Box();
        box.setLabelId(4L);
        box.setStartSec(0.1);
        box.setEndSec(0.9);
        box.setTranscript("你好");
        box.setTranslatedText("Hello");
        for (AnnotationTaskType task : AnnotationTaskType.values()) {
            if (!task.isAudio()) continue;
            AnnotationPayloads.validateAudio(task, Collections.singletonList(box), 1000L);
            AnnotationInstance instance = new AnnotationInstance();
            instance.setLabelId(4L);
            instance.setAnnotationType(AnnotationPayloads.geometry(task.getCode()));
            assertEquals(task.isAudioText() ? AlgorithmAnnotationTypeEnum.audio_text : AlgorithmAnnotationTypeEnum.audio_label, instance.getAnnotationType());
            instance.setAnnotationData(json.writeValueAsString(AnnotationPayloads.content(task.getCode(), box)));
            assertEquals(box, AnnotationPayloads.read(task.getCode(), Collections.singletonList(instance), json).get(0));
        }
        box.setTranslatedText(" ");
        assertThrows(ServiceException.class, () -> AnnotationPayloads.validateAudio(AnnotationTaskType.SPEECH_TRANSLATION, Collections.singletonList(box), 1000L));
        for (Double end : Arrays.asList(Double.NaN, -1.0, 0.1, 2.0)) {
            box.setEndSec(end);
            assertThrows(ServiceException.class, () -> AnnotationPayloads.validateAudio(AnnotationTaskType.SOUND_CLASSIFICATION, Collections.singletonList(box), 1000L));
        }
    }

    @Test void editorDoesNotDecodeImagesAndValidatesDuration() {
        DataManagementService data = mock(DataManagementService.class);
        IVlsAnnotationInstanceService annotations = mock(IVlsAnnotationInstanceService.class);
        DatasetAnnotationEditor editor = new DatasetAnnotationEditor(data, mock(DataMediaStorage.class), annotations, json, null);
        DatasetSnapshot snapshot = snapshot();
        when(data.snapshot(1L)).thenReturn(snapshot);
        when(data.sample(1L, 2L)).thenReturn(snapshot.getSamples().get(0));
        Map<String, Object> response = editor.read(1L, 2L);
        assertEquals(0, response.get("width"));
        assertEquals(1000L, response.get("mediaDurationMs"));
        DatasetAnnotationEditor.Edit edit = new DatasetAnnotationEditor.Edit();
        edit.setRevision((String) response.get("revision"));
        SmartAnnotationRequests.Box box = new SmartAnnotationRequests.Box();
        box.setLabelId(3L);
        edit.setBoxes(Collections.singletonList(box));
        box.setEndSec(4.0);
        assertThrows(ServiceException.class, () -> editor.save(1L, 2L, edit));
        box.setEndSec(1.0);
        editor.save(1L, 2L, edit);
        verify(annotations).batchSaveAnnotations(eq(1L), eq(2L), anyList());
    }

    private DatasetSnapshot snapshot() {
        DatasetSnapshot snapshot = new DatasetSnapshot();
        snapshot.setAnnotationType("sound_classification");
        AnnotationImage sample = new AnnotationImage();
        sample.setId(2L);
        sample.setMediaType("audio");
        sample.setMediaDurationMs(1000L);
        sample.setImageName("a.wav");
        snapshot.setSamples(Collections.singletonList(sample));
        snapshot.setInstances(Collections.emptyList());
        snapshot.setLabels(Collections.emptyList());
        return snapshot;
    }

    @Test void statisticsAndQualityAreModalitySpecific() {
        DatasetSnapshot snapshot = snapshot();
        AnnotationImage sample = snapshot.getSamples().get(0);
        assertTrue(DatasetPartitioner.usable(sample, true));
        assertFalse(DatasetPartitioner.usable(sample));
        AnnotationInstance instance = new AnnotationInstance();
        instance.setImageId(2L);
        snapshot.setInstances(Collections.singletonList(instance));
        Map<String, Object> stats = mock(DataManagementService.class, CALLS_REAL_METHODS).statistics(snapshot);
        assertEquals(1L, stats.get("eligible"));
        assertEquals(1L, stats.get("audios"));
        assertEquals(0L, stats.get("images"));
        sample.setQualityStatus("low");
        assertFalse(DatasetPartitioner.usable(sample, true));
        assertThrows(ServiceException.class, () -> AudioMedia.check("sound_classification", "x.jpg", null));
        assertThrows(ServiceException.class, () -> AudioMedia.check("sound_classification", "x.zip", "yolo"));
        assertThrows(ServiceException.class, () -> AudioMedia.check("object_detection", "x.wav", null));
    }

    @Test void rejectsVisualPackagesBeforeReadingStorage() {
        DataManagementService data = mock(DataManagementService.class);
        when(data.snapshotForVersion(1L)).thenReturn(snapshot());
        DatasetGenerationPreflight preflight = new DatasetGenerationPreflight(null, null, json);
        assertThrows(ServiceException.class, () -> preflight.check(1L, snapshot()));
        assertThrows(ServiceException.class, () -> new DataTrainingPublisher(data, null, null).publish(1L));
    }
}
