# 随数据包添加属性状态和译名

模组自带 28 个状态的简体中文。现有状态以地图的实体标签识别，例如 `BrokenRibcage`。地图修改聊天里使用的英文或翻译编号时，只要实体标签保持一致，装了模组的服务端仍能同步同一个状态。

地图作者可以在自己的数据包中创建 `data/ctt-health-display/stats/statuses.json`。每个条目的键是属性面板使用的固定标识。给已有状态更换实体标签时保留原来的键并修改 `tag`。新增状态时使用新的键。省略 `tag` 时使用条目的键，颜色采用 `#RRGGBB` 格式。

```json
{
  "BrokenRibcage": {
    "tag": "BrokenRibcage",
    "translations": {"zh_cn": "肋骨骨折", "en_us": "Broken Ribcage"}
  },
  "example_chilled": {
    "tag": "ExampleChilled",
    "color": "#55FFFF",
    "translations": {"zh_cn": "寒冷", "en_us": "Chilled"}
  }
}
```

服务端在启动或执行 `/reload` 后读取此文件。每个客户端按自己的游戏语言接收对应词条。新状态需要随数据包提供译名，也可以由客户端资源包在语言文件中提供 `ctt-health-display.stat.status.<标识>`。
