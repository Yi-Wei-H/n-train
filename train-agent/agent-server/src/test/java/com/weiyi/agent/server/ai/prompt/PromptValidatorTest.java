package com.weiyi.agent.server.ai.prompt;

import com.weiyi.agent.api.dto.APromptCheckDTO;
import com.weiyi.agent.server.config.AgentProperties;
import com.weiyi.common.core.exception.BusinessException;
import com.weiyi.common.core.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PromptValidatorTest {

    private final PromptValidator validator = new PromptValidator(new AgentProperties());

    @Test
    @DisplayName("已知节点契约通过校验并生成预览")
    void validKnownNodePrompt() {
        APromptCheckDTO dto = validator.validate("chat", true,
                "你是智能客服。",
                "记忆：{longTermMemory}\n摘要：{conversationSummary}\n卡片：{cardData}\n历史：{historyMessages}\n输入：{userContent}");
        assertTrue(dto.isValid());
        assertTrue(dto.isContractMatched());
        assertTrue(dto.getErrors().isEmpty());
        assertNotNull(dto.getRenderedUser());
        assertFalse(dto.getRenderedUser().contains("{"));
    }

    @Test
    @DisplayName("含未提供变量 {foo} 被拒并给出变量名")
    void rejectUnknownVariable() {
        BusinessException ex = assertThrows(BusinessException.class, () ->
                validator.assertValid("chat", true,
                        "系统提示词 {foo}",
                        "历史：{historyMessages}\n输入：{userContent}"));
        assertEquals(ErrorCode.PROMPT_INVALID.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("{foo}"));
    }

    @Test
    @DisplayName("缺少必含变量被拒")
    void rejectMissingRequiredVariable() {
        APromptCheckDTO dto = validator.validate("chat", true,
                "系统提示词",
                "只有历史：{historyMessages}");
        assertFalse(dto.isValid());
        assertTrue(dto.getErrors().stream().anyMatch(e -> e.contains("userContent")));
    }

    @Test
    @DisplayName("模板语法错误被拒")
    void rejectBrokenTemplateSyntax() {
        APromptCheckDTO dto = validator.validate("chat", true,
                "系统提示词 {unclosed",
                "历史：{historyMessages}\n输入：{userContent}");
        assertFalse(dto.isValid());
        assertTrue(dto.getErrors().stream().anyMatch(e -> e.contains("语法错误")));
    }

    @Test
    @DisplayName("未配置契约的新建节点不阻断入库（只提示警告）")
    void allowUnregisteredNewNodeWithWarning() {
        APromptCheckDTO dto = validator.validate("vip_service", true,
                "你是 VIP 客服。",
                "历史：{historyMessages}\n输入：{userContent}\n自定义：{vipLevel}");
        assertTrue(dto.isValid());
        assertFalse(dto.isContractMatched());
        assertFalse(dto.getWarnings().isEmpty());
        assertTrue(dto.getRenderedUser().contains("vipLevel"));
    }

    @Test
    @DisplayName("未配置契约的非节点提示词拒绝入库")
    void rejectUnregisteredNonNodePrompt() {
        APromptCheckDTO dto = validator.validate("unknown-system-prompt", false,
                "system",
                "user {userContent}");
        assertFalse(dto.isValid());
        assertTrue(dto.getErrors().stream().anyMatch(e -> e.contains("未在配置中登记")));
    }

    @Test
    @DisplayName("Nacos train-agent.yaml 中下划线与连字符契约 key 能正确绑定")
    void nacosYamlPromptContractsBindCleanly() throws Exception {
        Path yamlPath = Path.of("../../deploy/nacos/configs/train-agent.yaml");
        if (!Files.exists(yamlPath)) {
            yamlPath = Path.of("deploy/nacos/configs/train-agent.yaml");
        }
        assertTrue(Files.exists(yamlPath), "未找到 train-agent.yaml");
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("train-agent", new FileSystemResource(yamlPath));
        AgentProperties bound = new Binder(ConfigurationPropertySources.from(sources))
                .bind("ntrain.agent", AgentProperties.class)
                .get();
        Map<String, AgentProperties.PromptContract> contracts = bound.getOrchestration().getPromptContracts();
        assertNotNull(contracts.get("ticket_query"));
        assertNotNull(contracts.get("task-switch"));
        assertNotNull(contracts.get("memory-note-update"));
        assertTrue(contracts.get("task-switch").isStructuredOutput());
    }
}
