package io.github.byff.sesamey.data;

import java.util.LinkedHashMap;

//@Data
public final class ModelFields extends LinkedHashMap<String, ModelField<?>> {

    public void addField(ModelField<?> modelField) {
        put(modelField.getCode(), modelField);
    }

    /**
     * 批量绑定子字段的父开关：设置页据此在父开关开启时展开、关闭时收起。
     */
    public void bindParent(String parentCode, String... childCodes) {
        for (String childCode : childCodes) {
            ModelField<?> modelField = get(childCode);
            if (modelField != null) {
                modelField.setDependsOn(parentCode);
            }
        }
    }

}