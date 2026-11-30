# 文档证据检索

基于 [Apache Tika](https://github.com/apache/tika) 和 [Apache Lucene](https://github.com/apache/lucene) 的 Java 文档检索应用。上传 PDF、DOCX 或 UTF-8 TXT 后，可搜索原文片段并看到文件名称、文本提取片段序号以及 SHA-256 版本。适用于本机维护客服政策、操作手册或课程资料。

![文档证据检索](docs/workbench.png)

## 本地运行

使用 Java 21 和 Maven，在仓库目录运行。

```powershell
mvn clean package
java -jar target/document-evidence-search-1.0.0.jar
```

打开 <http://127.0.0.1:8095>。默认将索引保存在启动目录下的 `data/index`。浏览器与服务均可离线运行，首次构建需要下载依赖。

1. 用文档编号 `returns-policy` 上传 [试行版](examples/returns-policy-v1.txt)。
2. 搜「提交退换货申请」，查看结果中的「七日内」、文件名、提取片段和版本。
3. 重复上传同一文件，页面会显示「内容相同」。再用同一编号上传 [更新版](examples/returns-policy-v2.txt)，重新搜索应看到「十五日内」。

## 实现

| 环节 | 设计 |
| --- | --- |
| 解析 | Tika 3.4.0 按类型解析，限制单文件和提取文本大小。PDF 使用文本层，不运行 OCR。忽略嵌入附件。 |
| 同版本重放 | 文档编号标识逻辑来源，SHA-256 标识内容。相同来源和内容直接返回已有索引。 |
| 换版 | 解析完整之后，以同一文档编号批量替换其元数据与文本片段，再提交 Lucene 索引。解析失败时仍能搜索上一版。 |
| 检索 | Lucene 10.6.0 按分词匹配和 BM25 排序，最多返回 20 个片段。返回来自索引的原文，附来源和版本。 |

片段号基于提取顺序，PDF 页号和 Word 段落格式可能丢失。同一个词组跨越两个片段时可能无法匹配。应用默认回环监听，适合用可信本地文件演示。索引保存提取文本与元数据，原始文件由使用者自行保管。

## 验收

`mvn test` 覆盖真实 PDF、DOCX 字节和中文 TXT，检查同版本重放、损坏文件失败后上一版可读，以及替换后旧内容从搜索结果消失。浏览器验收使用 Chrome 和 Python Playwright，请在空测试索引上运行。

```powershell
python -m pip install playwright
python scripts/verify_browser.py
```

上游项目采用 Apache 2.0。本仓库以 Maven 依赖使用解析与检索引擎，应用新增版本更新、证据溯源、可复跑样例和工作台。版本可对照 [Tika 发行说明](https://tika.apache.org/download.html) 和 [Lucene 发行页](https://github.com/apache/lucene/releases/tag/releases/lucene/10.6.0)。
