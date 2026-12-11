# TradeSim 行情模块官方参考资料

核验及下载日期为 2026-12-08。交易所网页和当前栏目索引用于确认版本，归档附件保留下载时的原始字节。

| 机构和资料 | 版本及发布日期 | 本地原件 | 核验范围 |
|---|---|---|---|
| 上海证券交易所《证券交易业务指南第4号——证券代码段分配指南》 | 2026 年第 3 次修订，2026-08-31 发布并生效，上证函〔2026〕2857号 | [DOCX](sse-security-code-allocation-2026-rev3.docx) | 第三节的 600、601、603、605 主板 A 股，688 科创板股票、689 科创板存托凭证，900 B 股 |
| 深圳证券交易所《证券代码区间表》 | 2026 年 3 月修订，官方目录发布日为 2026-03-06 | [PDF](szse-security-code-ranges-2026-03.pdf) | 第 1 页 000、001 和 002–004，第 4 页 200–209 B 股、300000–309799 创业板、309800–309999 存托凭证 |
| 中航成飞股份有限公司换代码公告 | 公告 2025-027，2025-02-07 披露 | [PDF](avic-chengfei-code-change-2025-02-07.pdf) | 第 1 页的 300114 → 302132 与 2025-02-17 启用日期，属于发行人披露 |

深交所 2021-03-31 发布的两板合并通知（深证上〔2021〕339号）第 2 条提供主板 A 股 `000001–004999` 的整体范围。精确识别 `001` 段时同时使用 2026 年 3 月版第 1 页的存托凭证和 A 股划分。[两板合并通知][szse-merger]

原 `v0.5.0-security-classification-data-analysis.md` 的 2024 年版本和沪市待核备注属于当时的调查记录。本目录以本轮取得的官方目录与完整附件作后续核验依据。BaoStock 产品枚举与真实采样分别见[供应商接口说明][baostock]和[本地数据调查](../../testing/v0.5.0-security-classification-data-analysis.md)。

## 官方来源及文件校验

- 上交所 [发布通知][sse-notice]、[官方指南索引][sse-index]、[附件原始 URL][sse-file]。76,272 字节，SHA-256 `985519EF55E380EDF86729DB40D12674ECCB1DA89DACFD6809E1F17BE1E527C4`。
- 深交所 [官方技术资料目录][szse-index]、[附件原始 URL][szse-file]。125,348 字节，SHA-256 `1ACBB35917105252EDD5502377CC8CCFDD566D7CD62F37FC3838CF11483336C4`。
- 发行人 [法定披露附件原始 URL][avic-file]。368,686 字节，SHA-256 `90427F29E153DE4A4EBD236E25F226AC1B2A72911E0577A667A70076AD495F03`。

[sse-notice]: https://www.sse.com.cn/lawandrules/guide2025/stock/jyglywznylc/zn/c/c_20260831_10830433.shtml
[sse-index]: https://www.sse.com.cn/lawandrules/guide2025/stock/jyglywznylc/zn/
[sse-file]: https://www.sse.com.cn/lawandrules/guide2025/stock/jyglywznylc/zn/c/10830433/files/000c6553939f49729bfd31683c9fcbb2.docx
[szse-index]: https://www.szse.cn/marketServices/technicalservice/doc/
[szse-file]: https://www.szse.cn/marketServices/technicalservice/doc/P020260306733846760075.pdf
[szse-merger]: https://www.szse.cn/disclosure/notice/general/t20210331_585343.html
[avic-file]: https://static.cninfo.com.cn/finalpage/2025-02-07/1222485220.PDF
[baostock]: https://www.baostock.com/mainContent?file=stockBasic.md


## 北交所证券新旧代码对照表

- 官方原件：[新旧代码对照表](https://www.bse.cn/code_mapping/200025792.html)，页面发布日期 2025-09-12，本轮于 2026-12-09 复核。
- 本地 Java 分类资源 src/main/resources/market-data/bse-legacy-stock-codes.txt 由官方表中 248 个旧股票代码列提取。代码以 bj. 前缀输入时，可识别并作为合法沪深范围外证券 FILTERED。920 专用号段按批准规则 FILTERED。未知的北交所代码 REJECTED。
- 官方页面按动态表格提供内容，本仓库保存经提取的代码清单供离线分类和回归使用。
