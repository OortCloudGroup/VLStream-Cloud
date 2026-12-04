package com.ruoyi.vlstream.test.vlstream.service;

import com.ruoyi.vlstream.test.vlstream.data.AnnotationTaskType;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class AssistantOperationCommandTest {
    @Test void childCreationKeepsParentAndChildSeparate() {
        AssistantOperationCommand command = AssistantOperationCommand.parse("在算法分类「夜巡」下创建子分类「南门」");
        assertEquals("category_create_child", command.operation);
        assertEquals("夜巡", command.target);
        assertEquals("南门", command.name);
        assertNull(AssistantOperationCommand.parse("不要在算法分类「夜巡」下创建子分类「南门」"));
        assertNull(AssistantOperationCommand.parse("在算法分类「夜巡」下创建子分类「南门」然后删除父分类"));
    }
    @Test
    void immediateWritesRequireACompleteAffirmativeRequest() {
        assertNull(AssistantOperationCommand.parse("创建数据集项目"));
        assertNull(AssistantOperationCommand.parse("如果可以，请删除数据集「A」"));
        assertNull(AssistantOperationCommand.parse("创建数据集的方法"));
        assertNull(AssistantOperationCommand.parse("把数据集A改名为B吗"));
        assertNull(AssistantOperationCommand.parse("创建数据集「北门」并删除算法分类「X」"));
        assertEquals("北门", AssistantOperationCommand.parse("请创建数据集「北门」").name);
        assertEquals("category_rename", AssistantOperationCommand.parse("把算法分类「门」改名为「东门」").operation);
    }

    @Test
    void createsOnlyTheRequestedDatasetShape() {
        for (AnnotationTaskType type : AnnotationTaskType.values()) {
            AssistantOperationCommand command = AssistantOperationCommand.parse("请创建" + type.getLabel() + "数据集「北门样本」");
            assertEquals("dataset_create", command.operation);
            assertEquals("北门样本", command.name);
            assertEquals(type, command.annotationType);
        }
        assertEquals(AnnotationTaskType.DETECTION, AssistantOperationCommand.parse("新建目标检测数据集「北门」").annotationType);
        assertNull(AssistantOperationCommand.parse("如果合适，创建实例分割数据集「北门」"));
        assertNull(AssistantOperationCommand.parse("创建语义分割数据集「北门」吗"));
    }

    @Test
    void bindsOnlyUnquotedOrdinalsToListPositions() {
        assertEquals(12, AssistantOperationCommand.parse("把第十二个数据集改名为「验证集」").ordinal);
        assertEquals("第二个", AssistantOperationCommand.parse("删除数据集「第二个」").target);
        assertEquals(0, AssistantOperationCommand.parse("删除数据集「第二个」").ordinal);
    }
}
