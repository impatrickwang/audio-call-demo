package com.demo.textcall.simulation;

import com.demo.textcall.simulation.model.ModelStep;
import com.demo.textcall.simulation.model.Step;
import com.demo.textcall.simulation.model.ToolStep;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class ScenarioEngine {

    public List<Step> getScenario(String agentId) {
        return switch (agentId) {
            case "tool-chat" -> toolChatScenario();
            default -> simpleChatScenario();
        };
    }

    private List<Step> simpleChatScenario() {
        return List.of(
                new ModelStep(
                        "mock-gpt",
                        List.of("宁德时代", "今天", "上涨了", "3.2%，", "收盘价", "为", "201.32元，",
                                "成交量", "较昨日", "放大了", "约15%，", "整体", "表现", "强势。"),
                        200,
                        100
                )
        );
    }

    private List<Step> toolChatScenario() {
        return List.of(
                new ModelStep(
                        "mock-gpt",
                        List.of("好的，", "我来", "查询一下", "宁德时代", "的", "最新行情。"),
                        200,
                        100
                ),
                new ToolStep("get_stock_price", 800, "{\"symbol\":\"300750\",\"price\":201.32,\"change\":3.2}"),
                new ModelStep(
                        "mock-gpt",
                        List.of("根据", "最新数据，", "宁德时代（300750）", "今日", "上涨", "3.2%，",
                                "当前价格", "为", "201.32元。"),
                        200,
                        100
                )
        );
    }

}
