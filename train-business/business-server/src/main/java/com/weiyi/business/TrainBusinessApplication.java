package com.weiyi.business;

import com.weiyi.member.api.config.MemberApiFeignConfig;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * 业务域服务：列车（车次/车站/余票/座位）+ 订单（下单/支付/退款/关单）两个子域同库本地事务。
 * 对外提供 business-api 契约；消费 member-api 契约仅退款重试驱动（退票异步受理执行侧，
 * 见 doc/design/退票异步受理设计.md）。
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@MapperScan({"com.weiyi.business.ticket.infra.mapper", "com.weiyi.business.order.infra.mapper"})
@EnableFeignClients(basePackages = "com.weiyi.member.api",
        defaultConfiguration = {MemberApiFeignConfig.class})
public class TrainBusinessApplication {

    public static void main(String[] args) {
        SpringApplication.run(TrainBusinessApplication.class, args);
    }
}
