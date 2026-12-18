package com.fuan.notes.core.ai

/**
 * 星图 AI 的工具（docs/features/star-map-ai.md 第 4 节）。
 * 大模型只能通过这些工具操作应用；同一套「看」类操作也给面板按钮用（见 [StarMapActions]）。
 */
enum class AgentToolName(val raw: String) {
    SEARCH_NOTES("search_notes"),
    READ_NOTES("read_notes"),
    CLASSIFY_NOTES("classify_notes"),
    HIGHLIGHT("highlight"),
    FOCUS_STAR("focus_star"),
    GATHER("gather"),
    RESTORE("restore"),
    SET_LAYOUT("set_layout"),
    OPEN_CARD("open_card"),
    SET_TAGS("set_tags"),
    CREATE_NOTE_FROM("create_note_from"),
    // 画布（canvas-ai.md 第 5 节；星图里只给这四个，后三个必须指定画布）
    READ_CANVAS("read_canvas"),
    CREATE_CANVAS("create_canvas"),
    CANVAS_ADD("canvas_add"),
    CANVAS_CONNECT("canvas_connect"),
    // 只在画布里（canvas-ai.md 第 5 节 C2）
    CANVAS_FOCUS("canvas_focus"),
    CANVAS_ORGANIZE("canvas_organize"),
    RENAME_CANVAS("rename_canvas"),
    // 读图（spatial-camera-capture.md Phase 4）
    READ_IMAGE("read_image");

    /** 三类执行规则：读（并行，不改东西）、看（只改星空显示，逐个等动效）、写（改文件）。 */
    val kind: AgentToolKind
        get() = when (this) {
            SEARCH_NOTES, READ_NOTES, CLASSIFY_NOTES, READ_CANVAS, READ_IMAGE -> AgentToolKind.READ
            HIGHLIGHT, FOCUS_STAR, GATHER, RESTORE, SET_LAYOUT, OPEN_CARD, CANVAS_FOCUS -> AgentToolKind.LOOK
            SET_TAGS, CREATE_NOTE_FROM, CREATE_CANVAS, CANVAS_ADD, CANVAS_CONNECT, CANVAS_ORGANIZE, RENAME_CANVAS -> AgentToolKind.WRITE
        }

    companion object {
        /** 星图里给大模型的工具（canvas-ai.md「按界面给工具」：星图原有的 + create_canvas、read_canvas、canvas_add、canvas_connect）。 */
        val starMap: List<AgentToolName> = listOf(
            SEARCH_NOTES, READ_NOTES, CLASSIFY_NOTES, HIGHLIGHT, FOCUS_STAR, GATHER, RESTORE, SET_LAYOUT, OPEN_CARD,
            SET_TAGS, CREATE_NOTE_FROM, CREATE_CANVAS, READ_CANVAS, CANVAS_ADD, CANVAS_CONNECT,
        )

        /** 画布里给大模型的工具（canvas-ai.md「按界面给工具」+ read_image 读图 + rename_canvas 改名）。 */
        val canvas: List<AgentToolName> = listOf(
            SEARCH_NOTES, READ_NOTES, READ_CANVAS, READ_IMAGE, CLASSIFY_NOTES, CANVAS_FOCUS, CANVAS_ORGANIZE, CANVAS_ADD, CANVAS_CONNECT,
            SET_TAGS, CREATE_NOTE_FROM, RENAME_CANVAS,
        )

        fun of(raw: String): AgentToolName? = entries.firstOrNull { it.raw == raw }
    }
}

enum class AgentToolKind { READ, LOOK, WRITE }

/** 星海的排布方式（star-map.md「空间结构」）。 */
enum class StarLayoutMode(val raw: String) {
    FOLDER("folder"), TAG("tag"), TIME("time");

    companion object {
        fun of(raw: String?): StarLayoutMode? = entries.firstOrNull { it.raw == raw }
    }
}

enum class CardSize(val raw: String) {
    CARD("card"), READING("reading");

    companion object {
        fun of(raw: String?): CardSize? = entries.firstOrNull { it.raw == raw }
    }
}

/** 给大模型的工具定义（OpenAI 兼容 `tools` 数组）。描述写给模型看，用中文。与 visionOS `AgentToolSchemas` 同文。 */
object AgentToolSchemas {
    private fun fn(name: AgentToolName, description: String, properties: Map<String, Any?>, required: List<String>) = jobj(
        "type" to "function",
        "function" to jobj(
            "name" to name.raw,
            "description" to description,
            "parameters" to jobj("type" to "object", "properties" to properties, "required" to required),
        ),
    )

    private val paths = jobj("type" to "array", "items" to jobj("type" to "string"), "description" to "笔记路径（用工具返回或上下文里给出的 path）")
    private val stringArray = jobj("type" to "array", "items" to jobj("type" to "string"))
    private val searchFilterProps = jobj(
        "folder" to jobj("type" to "string", "description" to "只查这个文件夹下的笔记（含子文件夹；\"/\" 或 \"根目录\" 表示仅根目录），可空"),
        "tag" to jobj("type" to "string", "description" to "只查含这个标签的笔记（不带 #），可空"),
        "updated_within_days" to jobj("type" to "number", "description" to "只查最近 N 天内修改过的笔记，可空"),
        "linked_to" to jobj("type" to "string", "description" to "只查与指定笔记有双链关联（出链或反链）的笔记，填路径或标题，可空"),
        "untagged" to jobj("type" to "boolean", "description" to "true 时只查还没有任何标签的笔记，可空"),
    )

    fun definition(name: AgentToolName): JObject = when (name) {
        AgentToolName.SEARCH_NOTES -> fn(
            name,
            "在笔记库中查找：支持关键词模糊查找（应用逐篇判断相关度并按相关度点亮），也支持按文件夹、标签、最近修改天数、双链关联或无标签等结构化筛选（纯筛选时直接精准点亮，不传 keywords；两者也可组合）。返回结果编号 result_id（如 S1）。",
            jobj(
                "keywords" to stringArray + ("description" to "从用户的话扩写出的 3–10 个短词（2–6 字为宜），含同义词、相关专名与中英文；纯用下方筛选条件时可不传"),
                "intent" to jobj("type" to "string", "description" to "用户想找的内容，用一句完整的话复述"),
            ) + searchFilterProps,
            listOf("intent"),
        )
        AgentToolName.READ_NOTES -> fn(name, "读取笔记的标题、标签与正文（单篇过长时截断）。返回结果编号 result_id（如 R1）。", jobj("paths" to paths), listOf("paths"))
        AgentToolName.CLASSIFY_NOTES -> fn(
            name,
            "把笔记逐篇归到给定的类别之一，返回每篇的类别与把握和结果编号 result_id（如 C1）；把握太低的归为「其他」。要归类的笔记用 from_results 引用上一步的结果编号（推荐，不必重列路径），也可以用 paths 显式给出，两者可同时用。",
            jobj(
                "paths" to paths,
                "from_results" to stringArray + ("description" to "引用之前的结果编号，如 [\"S1\",\"S2\"]：搜索结果由应用按分堆线取足够相关的笔记"),
                "categories" to stringArray + ("description" to "类名，如 [\"观测记录\",\"星空知识\",\"装备准备\"]"),
            ),
            listOf("categories"),
        )
        AgentToolName.HIGHLIGHT -> fn(
            name,
            "点亮若干颗星，其余压暗。level 0–1 越大越亮。search_notes 已经自动点亮搜索结果，不必再为搜索结果调用。",
            jobj(
                "items" to jobj(
                    "type" to "array",
                    "items" to jobj(
                        "type" to "object",
                        "properties" to jobj("path" to jobj("type" to "string"), "level" to jobj("type" to "number")),
                        "required" to listOf("path", "level"),
                    ),
                ),
            ),
            listOf("items"),
        )
        AgentToolName.FOCUS_STAR -> fn(
            name, "让一颗星飞到用户正前方并选中、展开信息卡。用户直接说出笔记标题时可直接调用，不必先搜索。",
            jobj("path" to jobj("type" to "string", "description" to "笔记路径或标题")), listOf("path"),
        )
        AgentToolName.GATHER -> fn(
            name,
            "把若干颗星按组拉到用户面前，每组一团、上方浮着组名；其余的星退远变暗。一次最多 30 颗。用 from_result 引用归类结果编号（如 C1）时，每个类一堆、组名就是类名，归「其他」的不放；也可以用 groups 显式给出。返回结果编号 result_id（如 G1）。",
            jobj(
                "from_result" to jobj("type" to "string", "description" to "归类结果编号，如 C1"),
                "groups" to jobj(
                    "type" to "array",
                    "items" to jobj(
                        "type" to "object",
                        "properties" to jobj("label" to jobj("type" to "string"), "paths" to paths),
                        "required" to listOf("label", "paths"),
                    ),
                ),
            ),
            emptyList(),
        )
        AgentToolName.RESTORE -> fn(
            name,
            "不带参数：所有星回到原位，取消点亮、聚拢与选中（开着的卡片不关）。带 paths 或 group：只把这些拉到面前的星放回星海（如「把装备那堆放回去」用 group），其余保持；选中保留，面前的星全部放回后聚拢结束、点亮取消。",
            jobj(
                "paths" to stringArray + ("description" to "要放回的星（笔记路径或标题），可空"),
                "group" to jobj("type" to "string", "description" to "要整团放回的组名（星图现状「聚拢」里的组名），可空"),
            ),
            emptyList(),
        )
        AgentToolName.SET_LAYOUT -> fn(
            name, "切换星海的排布方式：folder 按文件夹、tag 按标签、time 按时间。",
            jobj("mode" to jobj("type" to "string", "enum" to listOf("folder", "tag", "time"))), listOf("mode"),
        )
        AgentToolName.OPEN_CARD -> fn(
            name, "在用户面前展开一篇笔记的卡片（星图里只读，不编辑）。size: card 名片，reading 阅读尺寸。",
            jobj("path" to jobj("type" to "string"), "size" to jobj("type" to "string", "enum" to listOf("card", "reading"))), listOf("path"),
        )
        AgentToolName.SET_TAGS -> fn(
            name,
            "给笔记加标签或去掉标签（只改 frontmatter 的 tags）。只加标签直接执行；要去掉标签时会先让用户确认。笔记可以用 from_result + group 引用聚拢结果里的一堆（如 G1 的「观测记录」），不必重列路径。",
            jobj(
                "paths" to paths,
                "from_result" to jobj("type" to "string", "description" to "聚拢或归类结果编号，如 G1"),
                "group" to jobj("type" to "string", "description" to "那次结果里的组名 / 类名"),
                "add" to stringArray + ("description" to "要加的标签，不带 #"),
                "remove" to stringArray + ("description" to "要去掉的标签，可空"),
            ),
            listOf("add"),
        )
        AgentToolName.CREATE_NOTE_FROM -> fn(
            name,
            "根据来源笔记新建一篇笔记。会先给用户看预览，确认后才写入；正文末尾的来源双链由应用自动附加，content 里不要写。先用 read_notes 读来源。",
            jobj(
                "sources" to paths,
                "title" to jobj("type" to "string"),
                "content" to jobj("type" to "string", "description" to "Markdown 正文"),
            ),
            listOf("sources", "title", "content"),
        )
        AgentToolName.CANVAS_FOCUS -> fn(
            name, "画布视图平移缩放到这些对象，其余对象淡下去；用户下一次操作或下一次请求时恢复。",
            jobj("items" to refsArg), listOf("items"),
        )
        AgentToolName.CANVAS_ORGANIZE -> fn(
            name,
            "把画布上的对象就地重排成组：每组排成网格、外面套一个带组名的分组框，组与组从左到右排。坐标由应用算，你只给分组结构。范围内原有的分组框按新结构替换（同名的沿用），连线保留、跟着对象走；不删除任何对象。只排范围内的对象，范围外的不动、也不会被框进新框。",
            jobj(
                "from_result" to jobj("type" to "string", "description" to "归类结果编号（如 C1）：每个类一组、组名就是类名，归「其他」的不进组"),
                "groups" to jobj(
                    "type" to "array",
                    "items" to jobj(
                        "type" to "object",
                        "properties" to jobj(
                            "label" to jobj("type" to "string"),
                            "color" to jobj("type" to "string", "enum" to CanvasColorsList, "description" to "1 红 2 橙 3 黄 4 绿 5 青 6 紫，可空"),
                            "items" to refsArg,
                        ),
                        "required" to listOf("label", "items"),
                    ),
                    "description" to "显式给出的分组（与 from_result 二选一，也可以同时用）",
                ),
                "scope" to jobj("type" to "string", "description" to "范围：缺省为这次请求的范围（选中的对象，没选就是整张画布）；all 整张画布；group:组名 某个组"),
                "keep_ungrouped" to jobj(
                    "type" to "boolean",
                    "description" to "缺省 true：范围内没进组的对象排成右侧一列。false：没进组的留在原位不动，用于「只把跟装备有关的拎出来成组，其余别动」这类说法",
                ),
            ),
            emptyList(),
        )
        AgentToolName.READ_CANVAS -> fn(
            name,
            "读一张画布：每个对象的 id、类型、文字（便签和文本取前 200 字，笔记卡给标题和路径）、所属分组和大致方位，所有组的名字与对象数，所有连线（两端与标注）。不返回坐标。返回结果编号 result_id（如 V1）。",
            jobj("canvas" to canvasArg, "group" to jobj("type" to "string", "description" to "只读这个组（组名），可空")),
            listOf("canvas"),
        )
        AgentToolName.CREATE_CANVAS -> fn(
            name,
            "在仓库里新建一张画布（.canvas 文件），由应用排好位置，直接执行、不出预览；返回路径与每个对象的 id。groups 每组一个带组名的分组框；不给 groups、items、from_result 时默认用用户面前的东西（聚拢的各团各成一组，其余打开的卡片零散放）。面前什么都没有时不新建。layout=keep_spatial 时按用户在空间里摆的左右上下排（不出分组框），用于「按我摆的位置做成画布」。",
            jobj(
                "title" to jobj("type" to "string", "description" to "画布标题（文件名）"),
                "folder" to jobj("type" to "string", "description" to "存放的文件夹，可空：缺省放来源笔记共同的上级文件夹"),
                "from_result" to jobj("type" to "string", "description" to "聚拢结果编号（如 G1，每团一组、组名即团名）或归类结果编号（如 C1，每类一组，「其他」不放）"),
                "groups" to jobj(
                    "type" to "array",
                    "items" to jobj(
                        "type" to "object",
                        "properties" to jobj(
                            "label" to jobj("type" to "string"),
                            "color" to jobj("type" to "string", "enum" to CanvasColorsList, "description" to "1 红 2 橙 3 黄 4 绿 5 青 6 紫，可空"),
                            "items" to itemsArg,
                        ),
                        "required" to listOf("label", "items"),
                    ),
                ),
                "items" to itemsArg,
                "links" to linksArg,
                "layout" to jobj("type" to "string", "enum" to listOf("auto", "keep_spatial"), "description" to "缺省 auto"),
            ),
            listOf("title"),
        )
        AgentToolName.CANVAS_ADD -> fn(
            name,
            "往一张已有画布里加对象，直接执行、不出预览。给了 group 的落进那个组、组的框随之撑大（组名用 read_canvas 返回的）；没给组或组旁放不下的放在视图中心的空位。已经在画布上的笔记不重复加。",
            jobj("canvas" to canvasArg, "items" to itemsArg),
            listOf("canvas", "items"),
        )
        AgentToolName.CANVAS_CONNECT -> fn(
            name,
            "在一张画布上加连线，可带标注（如「属于」）。两端可以是对象，也可以是分组框：用 note:路径、group:组名 或 node:ID（ID 来自 read_canvas / create_canvas 的返回）。同一对已连过就不重复加。",
            jobj("canvas" to canvasArg, "links" to linksArg),
            listOf("canvas", "links"),
        )
        AgentToolName.RENAME_CANVAS -> fn(
            name,
            "给当前画布起名或修改画布名称（重命名 .canvas 文件），直接执行、不出预览。title 不要带 .canvas 后缀。",
            jobj("title" to jobj("type" to "string", "description" to "新的画布名称（不含 .canvas 后缀）")),
            listOf("title"),
        )
        AgentToolName.READ_IMAGE -> fn(
            name,
            "读取画布上或仓库内的图片（执行 OCR 与画面解读，支持传入 focus 针对性追问）。支持传图片路径或 node:节点ID。返回摘要、识别文字、场景类型与标签。",
            jobj(
                "path" to jobj("type" to "string", "description" to "图片路径或画布图片节点引用（node:节点ID）"),
                "focus" to jobj("type" to "string", "description" to "可选的追问焦点，如「逐条列出白板上的待办」"),
            ),
            listOf("path"),
        )
    }

    private val CanvasColorsList = listOf("1", "2", "3", "4", "5", "6")
    private val refsArg = jobj(
        "type" to "array", "items" to jobj("type" to "string"),
        "description" to "画布对象的引用：node:节点ID（来自 read_canvas）、note:笔记路径（这篇的笔记卡）、group:组名（分组框）",
    )
    private val canvasArg = jobj("type" to "string", "description" to "画布的路径或标题（星图里必须指定）")
    private val itemsArg = jobj(
        "type" to "array",
        "description" to "对象。笔记卡写 {\"type\":\"note\",\"path\":\"笔记路径\"}，也可以直接写笔记路径字符串；便签 {\"type\":\"sticky\",\"content\":\"文字\"}；文本 {\"type\":\"text\",\"content\":\"文字\"}",
        "items" to jobj(
            "type" to "object",
            "properties" to jobj(
                "type" to jobj("type" to "string", "enum" to listOf("note", "sticky", "text")),
                "path" to jobj("type" to "string"),
                "content" to jobj("type" to "string"),
                "color" to jobj("type" to "string", "enum" to CanvasColorsList),
                "group" to jobj("type" to "string", "description" to "落进的组名（canvas_add 用）"),
            ),
        ),
    )
    private val linksArg = jobj(
        "type" to "array",
        "description" to "连线，两端用 note:路径、group:组名 或 node:ID",
        "items" to jobj(
            "type" to "object",
            "properties" to jobj(
                "from" to jobj("type" to "string"),
                "to" to jobj("type" to "string"),
                "label" to jobj("type" to "string", "description" to "标注，可空"),
            ),
            "required" to listOf("from", "to"),
        ),
    )

    /** 星图里的工具定义。 */
    val all: List<JObject> by lazy { AgentToolName.starMap.map(::definition) }

    /** 按白名单裁剪星图工具定义（null 表示全量）。 */
    fun forStarMap(allowed: Set<AgentToolName>?): List<JObject> =
        if (allowed == null) all else AgentToolName.starMap.filter { it in allowed }.map(::definition)

    /** 画布里的工具定义：搜索不点亮星、不暴露 canvas 参数（画布里只能改当前画布）、归类可以直接归画布对象（与 visionOS `canvasDefinition` 同文）。 */
    val canvas: List<JObject> by lazy { AgentToolName.canvas.map(::canvasDefinition) }

    /** 按白名单裁剪画布工具定义（null 表示全量）。 */
    fun forCanvas(allowed: Set<AgentToolName>?): List<JObject> =
        if (allowed == null) canvas else AgentToolName.canvas.filter { it in allowed }.map(::canvasDefinition)

    fun canvasDefinition(name: AgentToolName): JObject {
        return when (name) {
            AgentToolName.SEARCH_NOTES -> fn(
                name,
                "在笔记库中查找（支持关键词模糊查找，也支持按文件夹、标签、最近修改天数、双链关联或无标签筛选，keywords 与筛选条件至少给一个），返回结果和编号 result_id（如 S1）。只用于要往画布里加笔记、或要知道库里有什么时；画布上已有的对象用 read_canvas。",
                jobj(
                    "keywords" to stringArray + ("description" to "从用户的话扩写出的 3–10 个短词；纯用下方筛选条件时可不传"),
                    "intent" to jobj("type" to "string", "description" to "用户想找的内容，用一句完整的话复述"),
                ) + searchFilterProps,
                listOf("intent"),
            )
            AgentToolName.READ_CANVAS -> fn(
                name,
                "读当前画布：每个对象的 id、类型、文字（便签和文本取前 200 字，笔记卡给标题和路径，图片给文件名）、所属分组和大致方位，所有组的名字、对象数与方位，所有连线（两端与标注）。不返回坐标。返回结果编号 result_id（如 V1）。",
                jobj("scope" to jobj("type" to "string", "description" to "缺省为这次请求的范围；all 整张画布；selection 选中的；group:组名 某个组")),
                emptyList(),
            )
            AgentToolName.CLASSIFY_NOTES -> fn(
                name,
                "把画布对象或笔记逐个归到给定的类别之一（便签、文本按文字归类，笔记卡按对应的笔记归类，图片按视觉识别内容归类），返回每个的类别、把握和结果编号 result_id（如 C1）；把握太低的归为「其他」。items 给画布对象（node:ID）；不给 items、paths、from_results 时默认归类这次请求范围内的全部对象。",
                jobj(
                    "items" to refsArg, "paths" to paths,
                    "from_results" to stringArray + ("description" to "引用之前的搜索 / 读取结果编号"),
                    "categories" to stringArray + ("description" to "类名，如 [\"出发前\",\"现场\",\"回来后\"]"),
                ),
                listOf("categories"),
            )
            AgentToolName.CANVAS_ADD -> fn(
                name,
                "往当前画布里加对象，直接执行。给了已有组名（read_canvas 返回的）的落进那个组、框随之撑大（落进已有组的便签不写 color 时用组的颜色）；给了画布上还没有的新组名时会自动新建带名分组框；没给组或已有组旁放不下的放在视图中心的空位，多个时横排。已经在画布上的笔记不重复加。",
                jobj("items" to itemsArg),
                listOf("items"),
            )
            AgentToolName.CANVAS_CONNECT -> fn(
                name,
                "在当前画布上加连线，可带标注（如「属于」「导致」）。两端可以是对象，也可以是分组框：用 group:组名、node:ID 或 note:路径。同一对已连过就不重复加。",
                jobj("links" to linksArg),
                listOf("links"),
            )
            AgentToolName.CREATE_NOTE_FROM -> fn(
                name,
                "根据画布上的对象写一篇新笔记。sources 给画布的分组或对象（group:组名、node:ID、note:路径；整张画布给 all）：分组按成员展开——笔记卡读对应的笔记，便签和文本读文字，图片读取视觉内容与 OCR，组内连线及标注作为关系。不给 content 时只返回展开后的材料，让你先看清再写；给了 content 会先给用户看预览，确认后才写入（正文末尾的来源双链由应用自动附加，content 里不要写，但引用图片可用 ![[图片路径]] 保留溯源）。新增笔记的卡片落在来源右侧、从来源连一根线。",
                jobj(
                    "sources" to refsArg,
                    "title" to jobj("type" to "string"),
                    "content" to jobj("type" to "string", "description" to "Markdown 正文；不给则只返回材料"),
                    "place_on_canvas" to jobj(
                        "type" to "boolean",
                        "description" to "缺省 true：确认后把新笔记的卡片放到画布上（来源右侧的空位，连一根线）。用户只要笔记、不要卡片时给 false",
                    ),
                ),
                listOf("sources", "title"),
            )
            AgentToolName.SET_TAGS -> fn(
                name,
                "给笔记的 frontmatter 加或去标签。只在用户明确说「给笔记打标签」时用；画布上的「标签」用分组框的名字和颜色表示，不用它。可以用 from_result + group 引用归类结果里的一类（只对笔记卡有效）。",
                jobj(
                    "paths" to paths,
                    "from_result" to jobj("type" to "string", "description" to "归类结果编号，如 C1"),
                    "group" to jobj("type" to "string", "description" to "那次结果里的类名"),
                    "add" to stringArray + ("description" to "要加的标签，不带 #"),
                    "remove" to stringArray + ("description" to "要去掉的标签，可空"),
                ),
                listOf("add"),
            )
            else -> definition(name)
        }
    }
}
