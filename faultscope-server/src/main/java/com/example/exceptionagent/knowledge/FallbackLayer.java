package com.example.exceptionagent.knowledge;

public enum FallbackLayer {
    LAYER_1_EXACT(1, "精确命中"),
    LAYER_2_PARENT(2, "父类匹配"),
    LAYER_3_DOMAIN(3, "领域关键词"),
    LAYER_4_UNIVERSAL(4, "通用假设池");

    private final int level;
    private final String description;

    FallbackLayer(int level, String description) {
        this.level = level;
        this.description = description;
    }

    public int level() { return level; }
    public String description() { return description; }
}