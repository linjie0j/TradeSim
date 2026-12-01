
package com.tradesim.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.type.LogicalType;

/**
 * TradeSim Jackson 3 JSON 配置。
 *
 * 统一配置 JSON 反序列化规则，
 * 防止客户端提交未知字段或错误数据类型。
 */
@Configuration
public class JacksonConfig {

    /**
     * 配置严格 JSON 反序列化。
     */
    @Bean
    public JsonMapperBuilderCustomizer strictJsonCustomizer() {

        return builder -> {

            // 1. 拒绝 DTO 中不存在的 JSON 字段。
            // 例如 role、status、id、confirmPassword。
            builder.enable(
                    DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES
            );

            // 2. 禁止将其他 JSON 类型自动转换为 String。
            builder.withCoercionConfig(
                    LogicalType.Textual,
                    config -> {

                        // 禁止整数转换为字符串。
                        config.setCoercion(
                                CoercionInputShape.Integer,
                                CoercionAction.Fail
                        );

                        // 禁止浮点数转换为字符串。
                        config.setCoercion(
                                CoercionInputShape.Float,
                                CoercionAction.Fail
                        );

                        // 禁止布尔值转换为字符串。
                        config.setCoercion(
                                CoercionInputShape.Boolean,
                                CoercionAction.Fail
                        );

                        // 禁止数组转换为字符串。
                        config.setCoercion(
                                CoercionInputShape.Array,
                                CoercionAction.Fail
                        );

                    }
            );
        };
    }
}
