package com.ruoyi.vlstream.test.vlstream.service;

import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmModel;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmTraining;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import java.io.FileNotFoundException;
import com.ruoyi.vlstream.test.vlstream.controller.VlsAlgorithmTrainingController;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@org.junit.jupiter.api.Tag("dev")
class ModelClassesDownloadTest {
    @Test void downloadsClassesBoundToTrainingAndSavedModelPt() throws Exception {
        ModelFileDownloadService service = new ModelFileDownloadService();
        IVlsAlgorithmTrainingService trainings = mock(IVlsAlgorithmTrainingService.class);
        IVlsAlgorithmModelService models = mock(IVlsAlgorithmModelService.class);
        RemoteModelArtifactService artifacts = mock(RemoteModelArtifactService.class);
        ReflectionTestUtils.setField(service, "algorithmTrainingService", trainings);
        ReflectionTestUtils.setField(service, "algorithmModelService", models);
        ReflectionTestUtils.setField(service, "artifactService", artifacts);
        AlgorithmTraining training = new AlgorithmTraining(); training.setModelOutputPath("cloud-training/1/run/weights/best.pt");
        AlgorithmModel model = new AlgorithmModel(); model.setModelPath("cloud-training/1/older/weights/best.pt");
        when(trainings.getById(1L)).thenReturn(training); when(models.getById(2L)).thenReturn(model);
        String run = ModelClassFileService.storagePath(training.getModelOutputPath());
        String saved = ModelClassFileService.storagePath(model.getModelPath());
        when(artifacts.inspect(run)).thenReturn(new RemoteModelArtifactService.ArtifactMetadata("data.yaml", 3, "run-hash"));
        when(artifacts.inspect(saved)).thenReturn(new RemoteModelArtifactService.ArtifactMetadata("data.yaml", 3, "saved-hash"));
        MockHttpServletResponse first = new MockHttpServletResponse(), second = new MockHttpServletResponse();
        service.downloadTrainingModel(1L, "classes", first); service.downloadModel(2L, "classes", second);
        assertEquals("run-hash", first.getHeader("X-Model-SHA256"));
        assertEquals("saved-hash", second.getHeader("X-Model-SHA256"));
        verify(artifacts).stream(eq(run), any()); verify(artifacts).stream(eq(saved), any());
    }

    @Test void failedStorageReadDiscardsBufferedFileHeadersAndBytes() throws Exception {
        VlsAlgorithmTrainingController controller = new VlsAlgorithmTrainingController();
        ModelFileDownloadService service = mock(ModelFileDownloadService.class);
        ReflectionTestUtils.setField(controller, "modelFileDownloadService", service);
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setHeader("X-Request-Id", "keep");
        doAnswer(call -> {
            response.setHeader("Content-Disposition", "attachment; filename=best.pt");
            response.setHeader("X-Model-SHA256", "artifact-hash");
            response.setContentLengthLong(168312428);
            response.getOutputStream().write(new byte[]{1,2,3});
            throw new java.io.IOException("internal storage endpoint");
        }).when(service).downloadTrainingModel(1L, "pt", response);
        controller.downloadTrainingModel(1L, "pt", response);
        assertEquals(500, response.getStatus());
        assertEquals("Artifact download failed", response.getContentAsString());
        assertEquals(response.getContentAsByteArray().length, response.getContentLength());
        assertEquals("inline", response.getHeader("Content-Disposition"));
        assertEquals("", response.getHeader("X-Model-SHA256"));
        assertEquals("keep", response.getHeader("X-Request-Id"));
    }

    @Test void bothDownloadsReturnASafeGatewayFailureWhenTheStoredObjectCannotBeOpened() throws Exception {
        ModelFileDownloadService service = mock(ModelFileDownloadService.class);
        VlsAlgorithmTrainingController training = new VlsAlgorithmTrainingController();
        ReflectionTestUtils.setField(training,"modelFileDownloadService",service);
        com.ruoyi.vlstream.test.vlstream.controller.VlsAlgorithmModelController model =
            new com.ruoyi.vlstream.test.vlstream.controller.VlsAlgorithmModelController(null,service,null);
        for (boolean saved : new boolean[]{false,true}) {
            MockHttpServletResponse response = new MockHttpServletResponse();
            response.setHeader("X-Model-SHA256","not-valid-for-error");
            response.getOutputStream().write(new byte[]{1,2,3});
            ModelArtifactObjectStore.ArchiveReadException error = new ModelArtifactObjectStore.ArchiveReadException(new RuntimeException("private-endpoint"));
            if(saved) {
                doThrow(error).when(service).downloadModel(1L,"pt",response); model.downloadModelFile(1L,"pt",response);
            } else {
                doThrow(error).when(service).downloadTrainingModel(1L,"pt",response); training.downloadTrainingModel(1L,"pt",response);
            }
            assertEquals(502,response.getStatus());assertEquals("Registered archive could not be read",response.getContentAsString());
            assertEquals("",response.getHeader("X-Model-SHA256"));assertEquals("inline",response.getHeader("Content-Disposition"));
            assertEquals(response.getContentAsByteArray().length,response.getContentLength());
        }
    }

    @Test void missingTrainingCannotResolveAnArtifactPath() {
        ModelFileDownloadService service = new ModelFileDownloadService();
        IVlsAlgorithmTrainingService trainings = mock(IVlsAlgorithmTrainingService.class);
        RemoteModelArtifactService artifacts = mock(RemoteModelArtifactService.class);
        ReflectionTestUtils.setField(service, "algorithmTrainingService", trainings);
        ReflectionTestUtils.setField(service, "artifactService", artifacts);
        assertThrows(FileNotFoundException.class, () -> service.downloadTrainingModel(99L, "classes", new MockHttpServletResponse()));
        verifyNoInteractions(artifacts);
    }
}
