package com.mrfeng.kivotoschat

import org.json.JSONObject

internal val mixedWorkflowTemplate = """
    Python -> data.csv：生成 name,value 两列，A 为 10，B 为 20
    Python 1:data.csv -> chart.png：读取 CSV，用 Pillow 绘制中文标题「库存对比」的柱状图，保存 chart.png
    Excel 1:data.csv -> 库存.xlsx
    Word 1:data.csv、2:chart.png、3:库存.xlsx -> 库存核对.docx
    校验 4:库存核对.docx、3:库存.xlsx -> hashes.txt
""".trimIndent()

internal fun mixedWorkflowCommand(text: String): String? {
    val lines = text.trim().lines()
    val header = lines.first().trim().trimEnd('：', ':')
    return if (header in setOf("/混合流程", "/流程 混合", "安排混合流程", "创建混合流程"))
        lines.drop(1).joinToString("\n").trim() else null
}

private val stepPattern = Regex(
    """(Python|研读|检索|校验|Word|Excel)(?:\s+(.+?))?\s*->\s*([^：:]+?)(?:[：:]\s*(.+))?""",
    RegexOption.IGNORE_CASE
)
private val stepFile = Regex("""[\p{L}\p{N}_\u3400-\u9fff ()-]{1,100}\.(png|jpg|jpeg|txt|csv|json|docx|xlsx|pptx|pdf)""")
private val referenceSeparator = Regex("[、，,]")

internal fun mixedWorkflowGoals(text: String, inputs: Set<String>): List<String> =
    workflowGoals(text).also { goals ->
        val declaredFiles = mutableListOf<String>()
        goals.forEachIndexed { index, line ->
            val prefix = "第 "+(index + 1)+" 步"
            val match = requireNotNull(stepPattern.matchEntire(line)) { "$prefix 格式为「工具 来源 -> 文件名：要求」。" }
            val (tool, rawRefs, rawOutput, rawGoal) = match.destructured
            val output = rawOutput.trim()
            val goal = rawGoal.trim()
            val python = tool.equals("Python", true)
            val word = tool.equals("Word", true)
            val excel = tool.equals("Excel", true)
            val extension = when {
                word -> ".docx"
                excel -> ".xlsx"
                else -> ".txt"
            }
            require(stepFile.matches(output) && (python || output.endsWith(extension))) {
                "$prefix 的产物文件名或扩展名不符合所选工具。"
            }
            require(goal.isNotEmpty() == (python || tool == "检索") && (tool != "检索" || goal.length <= 120)) {
                "$prefix 只有 Python 和检索填写冒号后的要求，检索关键词最多 120 字。"
            }
            val refs = if (rawRefs.isBlank()) emptyList() else rawRefs.split(referenceSeparator)
            require(refs.size <= 5 && (python || refs.isNotEmpty())) { "$prefix 最多引用 5 份资料，此工具需要至少一份。" }
            val seen = mutableSetOf<Pair<String, String>>()
            refs.forEach { raw ->
                val origin = raw.trim().substringBefore(':')
                val name = raw.substringAfter(':', "").trim()
                require(seen.add(origin to name)) { "$prefix 重复引用了 $name。" }
                if (excel) require(name.endsWith(".csv", ignoreCase = true)) { "$prefix 的 Excel 步骤需要 CSV。" }
                if (word) require(name.substringAfterLast('.').lowercase() in setOf("png", "jpg", "jpeg", "csv", "txt", "json", "docx", "xlsx")) {
                    "$prefix 的 Word 步骤支持图片、文本、DOCX 与 XLSX。"
                }
                if (origin == "资料") {
                    require(!word && tool != "校验" && name in inputs) { "$prefix 不能读取初始资料 $name，请检查工具和已选文件名。" }
                } else {
                    val number = origin.toIntOrNull()
                    require(number != null && number.toString() == origin && number in 1..index && stepFile.matches(name)) {
                        "$prefix 请引用前序步骤，例如「1:data.csv」。"
                    }
                    require(declaredFiles[number - 1] == name) { "$prefix 的 $name 与第 $number 步声明的产物名不一致。" }
                    if (python) require(workshopReadableFile(name)) { "$prefix 请先将 $name 研读为文字，再交给 Python。" }
                }
            }
            declaredFiles += output
        }
    }

internal fun mixedWorkflowToolLabel(kind: String) = when (kind) {
    "python" -> "Python · 隔离执行器"
    "read" -> "研读 · 服务器"
    "search" -> "检索 · 服务器"
    "verify" -> "校验 · 服务器"
    "word" -> "Word · 服务器"
    "excel" -> "Excel · 服务器"
    else -> ""
}

internal fun mixedWorkflowSourceLines(step: JSONObject): List<String> {
    val sources = step.optJSONArray("sources") ?: return emptyList()
    return (0 until sources.length()).mapNotNull { index ->
        val source = sources.optJSONObject(index) ?: return@mapNotNull null
        val number = source.optInt("step")
        val origin = if (number == 0) "初始资料" else "第 $number 步"
        val name = source.optString("name")
        val hash = source.optString("hash").take(12)
        "$origin · $name · SHA256 $hash"
    }
}
