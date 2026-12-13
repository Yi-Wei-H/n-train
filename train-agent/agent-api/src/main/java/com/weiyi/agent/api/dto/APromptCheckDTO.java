package com.weiyi.agent.api.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 提示词校验与样例预览结果。
 */
@Data
public class APromptCheckDTO {

    /** 是否校验通过 */
    private boolean valid;

    /** 是否命中配置中的变量契约 */
    private boolean contractMatched;

    /** 命中的契约标识（nodeKey 或非节点提示词 name） */
    private String contractKey;

    /** 阻断保存的错误列表 */
    private List<String> errors = new ArrayList<>();

    /** 非阻断提示（如新节点尚未配置契约） */
    private List<String> warnings = new ArrayList<>();

    private List<String> allowedSystemVars = new ArrayList<>();

    private List<String> allowedUserVars = new ArrayList<>();

    private List<String> requiredSystemVars = new ArrayList<>();

    private List<String> requiredUserVars = new ArrayList<>();

    /** 样例变量渲染后的 system 提示词 */
    private String renderedSystem;

    /** 样例变量渲染后的 user 提示词 */
    private String renderedUser;
}
