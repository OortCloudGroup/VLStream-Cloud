package com.ruoyi.vlstream.test.vlstream.data;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.data.SmartAnnotationRequests.Box;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AnnotationImage;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.AnnotationInstance;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class SampleIterationTest {
    @Test void legacyDetectionMetricsRequireCompleteBestValidation() {
        String header = "\033[K   Class  Images Instances Box(P R mAP50 mAP50-95): 100%\r\n";
        String table = header + " all 2 2 0.743 0.5 0.506 0.502\n";
        String best = "Validating /output/weights/best.pt...\n" + table;
        assertTrue(IterationAnalysisService.finalDetectionMetrics(table + "Training complete").isEmpty());
        assertTrue(IterationAnalysisService.finalDetectionMetrics(best).isEmpty());
        assertTrue(IterationAnalysisService.finalDetectionMetrics(best.replace("0.506", "NaN") + "Training complete").isEmpty());
        assertEquals(0.506, IterationAnalysisService.finalDetectionMetrics(table + best + "Training complete").get("map50"));
    }
    private Box region(double x, double y, double w, double h) {
        Box box = new Box();
        box.setLabelId(1L); box.setX(x); box.setY(y); box.setWidth(w); box.setHeight(h);
        return box;
    }

    @Test void pixelsAndBoxesUseTheSameTransform() {
        BufferedImage image = new BufferedImage(10, 20, BufferedImage.TYPE_INT_RGB);
        image.setRGB(2, 4, 0x007755);
        for (String op : Arrays.asList("rotate90", "rotate180", "rotate270", "flipX", "flipY", "crop")) {
            SampleTransform transform = new SampleTransform(op, 10, 20);
            Box target = transform.apply("object_detection", Collections.singletonList(region(2, 4, 1, 1))).get(0);
            BufferedImage output = transform.apply(image);
            assertEquals(0x007755, output.getRGB(target.getX().intValue(), target.getY().intValue()) & 0xffffff, op);
        }
        for (String op : Arrays.asList("brighten", "darken", "saturate", "desaturate"))
            assertNotEquals(image.getRGB(2, 4), new SampleTransform(op, 10, 20).apply(image).getRGB(2, 4));
    }

    @Test void cropClipsTargetsAndDropsEmptyMasks() {
        SampleTransform crop = new SampleTransform("crop", 10, 10);
        List<Box> result = crop.apply("object_detection", Arrays.asList(region(0, 0, 1, 1), region(0, 0, 4, 5)));
        assertEquals(1, result.size());
        assertEquals(3d, result.get(0).getWidth());
        assertEquals(4d, result.get(0).getHeight());
        Box mask = region(0, 0, 4, 5);
        BitSet pixels = new BitSet(); pixels.set(0);
        mask.setMaskData(AnnotationMask.encode(pixels, 4, 5));
        assertTrue(crop.apply("instance_segmentation", Collections.singletonList(mask)).isEmpty());
        pixels.set(10);
        mask.setMaskData(AnnotationMask.encode(pixels, 4, 5));
        Box cropped = crop.apply("instance_segmentation", Collections.singletonList(mask)).get(0);
        assertEquals(BitSet.valueOf(new long[]{16}), AnnotationMask.decode(cropped.getMaskData(), 3, 4));
    }

    @Test void preservesSemanticCoverageAndClassification() {
        Box a = region(0, 0, 3, 2);
        Box b = region(0, 0, 3, 2);
        b.setLabelId(2L);
        a.setMaskData(AnnotationMask.encode(BitSet.valueOf(new long[]{1}), 3, 2));
        b.setMaskData(AnnotationMask.encode(BitSet.valueOf(new long[]{62}), 3, 2));
        SampleTransform rotate = new SampleTransform("rotate90", 3, 2);
        List<Box> targets = rotate.apply("semantic_segmentation", Arrays.asList(a, b));
        assertEquals(BitSet.valueOf(new long[]{2}), AnnotationMask.decode(targets.get(0).getMaskData(), 2, 3));
        Box classification = new Box(); classification.setLabelId(7L);
        assertEquals(7L, rotate.apply("image_classification", Collections.singletonList(classification)).get(0).getLabelId());
    }

    private AnnotationImage sample(long id, String split) {
        AnnotationImage sample = new AnnotationImage();
        sample.setId(id); sample.setDatasetSplit(split); sample.setContentSha256("hash" + id);
        return sample;
    }

    @Test void keepsVariantsOriginalsAndSyntheticImagesOutOfValidation() {
        AnnotationImage original = sample(1,"train"), variant = sample(2,"train"), generated = sample(3,"train");
        variant.setOriginSha256(original.getContentSha256()); generated.setSyntheticReviewId("review");
        List<AnnotationImage> images = Arrays.asList(original, variant, generated, sample(4,"val"));
        DataRequests.Split split = new DataRequests.Split();
        assertEquals("val", DatasetPartitioner.partition(images, Collections.emptyMap(), split).get(4L));
        split.setMode("manual"); split.setValidationIds(Collections.singletonList(1L));
        assertThrows(ServiceException.class, () -> DatasetPartitioner.partition(images, Collections.emptyMap(), split));
    }

    @Test void frozenUsageCountsOnlyTrainedSamplesAndChecksAnnotations() {
        DatasetSnapshot snapshot = new DatasetSnapshot();
        AnnotationImage a = sample(1, "train"), b = sample(2, "val"), c = sample(3, "train");
        a.setReturnKind("hard"); a.setAugmentation("crop"); b.setReturnKind("hard"); c.setSyntheticReviewId("unused");
        snapshot.setLabels(Collections.emptyList()); snapshot.setSamples(Arrays.asList(a, b, c));
        AnnotationInstance x = new AnnotationInstance(), y = new AnnotationInstance();
        x.setImageId(1L); y.setImageId(2L); y.setAnnotationData("original");
        snapshot.setInstances(Arrays.asList(x, y));
        assertNull(IterationAnalysisService.usage(snapshot).get("synthetic"));
        snapshot.setIterationTracked(true);
        Map<String, Object> usage = IterationAnalysisService.usage(snapshot);
        assertEquals(1, usage.get("returned")); assertEquals(1, usage.get("augmented")); assertEquals(0, usage.get("synthetic"));
        y.setAnnotationData("changed");
        assertNotEquals(usage.get("validationDigest"), IterationAnalysisService.usage(snapshot).get("validationDigest"));
        b.setContentSha256(null);
        assertNull(IterationAnalysisService.usage(snapshot).get("validationDigest"));
    }
}
