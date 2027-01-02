package com.huimao.wechatnotifyevo

/**
 * Pure, JVM-testable policies for Shizuku virtual-display inline WeChat reply.
 * Contains no Android framework calls so every guardrail is covered by host unit tests.
 */
object ShizukuReplyPolicy {
    const val REMOTE_INPUT_KEY = "key_shizuku_reply"
    const val DEFAULT_TIMEOUT_MS = 7_500L
    const val DISPLAY_WIDTH = 720
    const val DISPLAY_HEIGHT = 1280
    const val DISPLAY_DPI = 320

    // Internal DisplayManager virtual display flags (aligned with scrcpy NewDisplayCapture).
    const val VIRTUAL_DISPLAY_FLAG_PUBLIC = 1 shl 0
    const val VIRTUAL_DISPLAY_FLAG_PRESENTATION = 1 shl 1
    const val VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY = 1 shl 3
    const val VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH = 1 shl 6
    const val VIRTUAL_DISPLAY_FLAG_ROTATES_WITH_CONTENT = 1 shl 7
    const val VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
    const val VIRTUAL_DISPLAY_FLAG_TRUSTED = 1 shl 10
    const val VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP = 1 shl 11
    const val VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED = 1 shl 12
    const val VIRTUAL_DISPLAY_FLAG_TOUCH_FEEDBACK_DISABLED = 1 shl 13
    const val VIRTUAL_DISPLAY_FLAG_OWN_FOCUS = 1 shl 14
    const val VIRTUAL_DISPLAY_FLAG_DEVICE_DISPLAY_GROUP = 1 shl 15

    private val TRAILING_GROUP_COUNT = Regex("""[\s\u00A0]*[(（]\d+[)）]\s*$""")
    private val MULTI_SPACE = Regex("""\s+""")
    private val INVISIBLE_MARKS = Regex("""[\u200B-\u200F\u202A-\u202E\u2066-\u2069\uFEFF]""")
    private val WECHAT_TALKBACK_TITLE = Regex("""^(?:当前所在页面[,，\s]*)?与(.+)的聊天$""")

    private val SEND_LABELS = setOf("发送", "发 送", "傳送", "传 送", "send")
    private val KEYBOARD_SWITCH_HINTS = listOf("切换到键盘", "切换键盘", "文字输入", "keyboard")

    data class NodeSnapshot(
        val index: Int,
        val className: String,
        val text: String?,
        val contentDescription: String?,
        val editable: Boolean,
        val clickable: Boolean,
        val visibleToUser: Boolean,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    )

    data class ReplyResult(
        val ok: Boolean,
        val code: String,
        val detail: String,
    )

    fun encodeOk(detail: String): String = "OK|OK|${detail.replace('\n', ' ')}"

    fun encodeError(code: String, detail: String): String =
        "ERR|$code|${detail.replace('\n', ' ')}"

    fun parseResult(raw: String?): ReplyResult {
        if (raw.isNullOrBlank()) {
            return ReplyResult(false, "EMPTY_RESPONSE", "Shizuku 服务未返回结果")
        }
        val parts = raw.split("|", limit = 3)
        val status = parts.getOrNull(0).orEmpty()
        val code = parts.getOrNull(1).orEmpty().ifBlank { "UNKNOWN" }
        val detail = parts.getOrNull(2).orEmpty()
        return ReplyResult(ok = status == "OK", code = code, detail = detail)
    }

    /**
     * Ordered VirtualDisplay flag candidates: full scrcpy-compatible trusted flags first,
     * falling back to leaner trusted flags if a vendor ROM rejects optional flags.
     */
    fun virtualDisplayFlagCandidates(sdkInt: Int): List<Int> {
        val base = VIRTUAL_DISPLAY_FLAG_PUBLIC or
            VIRTUAL_DISPLAY_FLAG_PRESENTATION or
            VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
            VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH or
            VIRTUAL_DISPLAY_FLAG_ROTATES_WITH_CONTENT or
            VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL

        val full = buildIntFlags(base, sdkInt, includeOptional = true)
        val lean = if (sdkInt >= 30) base or VIRTUAL_DISPLAY_FLAG_TRUSTED else base
        return listOf(full, lean, base).distinct()
    }

    private fun buildIntFlags(base: Int, sdkInt: Int, includeOptional: Boolean): Int {
        var flags = base
        if (sdkInt >= 33) {
            flags = flags or VIRTUAL_DISPLAY_FLAG_TRUSTED
            if (includeOptional) {
                flags = flags or
                    VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP or
                    VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED or
                    VIRTUAL_DISPLAY_FLAG_TOUCH_FEEDBACK_DISABLED
            }
            if (sdkInt >= 34 && includeOptional) {
                flags = flags or
                    VIRTUAL_DISPLAY_FLAG_OWN_FOCUS or
                    VIRTUAL_DISPLAY_FLAG_DEVICE_DISPLAY_GROUP
            }
        } else if (sdkInt >= 30) {
            flags = flags or VIRTUAL_DISPLAY_FLAG_TRUSTED
        }
        return flags
    }

    fun normalizeTitle(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val stripped = raw.replace(INVISIBLE_MARKS, "")
        val collapsed = stripped.trim().replace(MULTI_SPACE, " ")
        val unwrapped = WECHAT_TALKBACK_TITLE.matchEntire(collapsed)?.groupValues?.getOrNull(1) ?: collapsed
        return unwrapped.trim().replace(TRAILING_GROUP_COUNT, "").trim()
    }

    fun titlesMatch(candidate: String?, expectedTitle: String): Boolean {
        val expected = normalizeTitle(expectedTitle)
        if (expected.isEmpty() || candidate.isNullOrBlank()) return false
        if (singleLineTitleMatches(candidate, expected)) return true
        // Support multi-line WeChat headers such as "Name\n@Company" or "Name\n对方正在输入...".
        val firstLine = candidate.lineSequence().firstOrNull()?.trim().orEmpty()
        return firstLine.isNotEmpty() && firstLine != candidate.trim() && singleLineTitleMatches(firstLine, expected)
    }

    private fun singleLineTitleMatches(candidate: String, expectedNormalized: String): Boolean {
        val actual = normalizeTitle(candidate)
        if (actual.isEmpty()) return false
        if (actual == expectedNormalized) return true
        // Support ellipsized long group/contact titles in WeChat's top app bar (e.g. "很长的群聊名称…").
        val prefix = when {
            actual.endsWith("…") -> actual.dropLast(1).trim()
            actual.endsWith("...") -> actual.dropLast(3).trim()
            else -> null
        }
        return prefix != null && prefix.length >= 6 && expectedNormalized.startsWith(prefix)
    }

    private fun effectiveNodeVisible(
        node: NodeSnapshot,
        anyVisibleInFrame: Boolean,
        displayWidth: Int,
        displayHeight: Int,
    ): Boolean {
        if (node.right <= node.left || node.bottom <= node.top) return false
        if (anyVisibleInFrame) return node.visibleToUser
        // Some OEM ROMs report isVisibleToUser=false for every node on an off-screen VirtualDisplay.
        return node.left >= 0 && node.top >= 0 &&
            node.right <= displayWidth + 16 && node.bottom <= displayHeight + 16
    }

    /**
     * Checks whether the WeChat chat top bar contains a visible text node matching expectedTitle.
     * Strictly scoped to the top 24% of the virtual display so chat message bubbles cannot spoof it.
     */
    fun hasMatchingChatTitle(
        nodes: List<NodeSnapshot>,
        expectedTitle: String,
        displayHeight: Int = DISPLAY_HEIGHT,
        displayWidth: Int = DISPLAY_WIDTH,
    ): Boolean {
        val anyVisible = nodes.any { it.visibleToUser }
        val maxTop = (displayHeight * 0.24f).toInt()
        return nodes.any { node ->
            effectiveNodeVisible(node, anyVisible, displayWidth, displayHeight) &&
                node.top in 0..maxTop &&
                (titlesMatch(node.text, expectedTitle) || titlesMatch(node.contentDescription, expectedTitle))
        }
    }

    /**
     * Checks whether expectedTitle appears anywhere in the node tree (for sanitized diagnostics only,
     * never used to authorize sending).
     */
    fun hasMatchingTitleAnywhere(
        nodes: List<NodeSnapshot>,
        expectedTitle: String,
    ): Boolean = nodes.any { node ->
        titlesMatch(node.text, expectedTitle) || titlesMatch(node.contentDescription, expectedTitle)
    }

    /**
     * Checks whether expectedTitle appears as a substring of any node text/desc (sanitized diagnostics only).
     */
    fun hasSubstringMatchAnywhere(
        nodes: List<NodeSnapshot>,
        expectedTitle: String,
    ): Boolean {
        val expected = normalizeTitle(expectedTitle)
        if (expected.isEmpty()) return false
        return nodes.any { node ->
            node.text?.replace(INVISIBLE_MARKS, "")?.contains(expected) == true ||
                node.contentDescription?.replace(INVISIBLE_MARKS, "")?.contains(expected) == true
        }
    }

    /** Finds the bottom-bar message EditText on the chat screen (tolerating an open IME). */
    fun findMessageInputIndex(
        nodes: List<NodeSnapshot>,
        displayHeight: Int = DISPLAY_HEIGHT,
        displayWidth: Int = DISPLAY_WIDTH,
    ): Int? {
        val anyVisible = nodes.any { it.visibleToUser }
        val minTop = (displayHeight * 0.30f).toInt()
        val candidates = nodes.filter { node ->
            effectiveNodeVisible(node, anyVisible, displayWidth, displayHeight) &&
                node.top >= minTop &&
                (node.editable || node.className.endsWith("EditText"))
        }
        return candidates.maxByOrNull { it.bottom }?.index
    }

    /** Finds WeChat's voice-to-keyboard toggle button when the chat opens in voice mode. */
    fun findKeyboardSwitchIndex(
        nodes: List<NodeSnapshot>,
        displayHeight: Int = DISPLAY_HEIGHT,
        displayWidth: Int = DISPLAY_WIDTH,
    ): Int? {
        val anyVisible = nodes.any { it.visibleToUser }
        val minTop = (displayHeight * 0.60f).toInt()
        return nodes.firstOrNull { node ->
            if (!effectiveNodeVisible(node, anyVisible, displayWidth, displayHeight) || node.top < minTop) {
                return@firstOrNull false
            }
            val desc = node.contentDescription?.lowercase().orEmpty()
            val text = node.text?.lowercase().orEmpty()
            KEYBOARD_SWITCH_HINTS.any { hint -> desc.contains(hint) || text.contains(hint) }
        }?.index
    }

    /**
     * Finds the bottom-right "发送" / "Send" button.
     * When [inputNode] is provided, requires the Send button to sit in the same horizontal row
     * to the right of the input box, eliminating any chance of clicking a chat message bubble.
     */
    fun findSendButtonIndex(
        nodes: List<NodeSnapshot>,
        displayWidth: Int = DISPLAY_WIDTH,
        displayHeight: Int = DISPLAY_HEIGHT,
        inputNode: NodeSnapshot? = null,
    ): Int? {
        val anyVisible = nodes.any { it.visibleToUser }
        val minTop = (displayHeight * 0.30f).toInt()
        val minLeft = (displayWidth * 0.50f).toInt()
        val verticalTol = maxOf(48, (displayHeight * 0.05f).toInt())
        val horizTol = maxOf(36, (displayWidth * 0.06f).toInt())
        val candidates = nodes.filter { node ->
            if (!effectiveNodeVisible(node, anyVisible, displayWidth, displayHeight) ||
                node.top < minTop || node.left < minLeft
            ) {
                return@filter false
            }
            if (inputNode != null) {
                val alignedRow = node.bottom >= inputNode.top - verticalTol &&
                    node.top <= inputNode.bottom + verticalTol &&
                    node.left >= inputNode.right - horizTol
                if (!alignedRow) return@filter false
            }
            val textNorm = node.text?.trim()?.lowercase().orEmpty()
            val descNorm = node.contentDescription?.trim()?.lowercase().orEmpty()
            textNorm in SEND_LABELS || descNorm in SEND_LABELS
        }
        return candidates.sortedWith(
            compareByDescending<NodeSnapshot> { it.className.endsWith("Button") }
                .thenByDescending { it.clickable }
                .thenByDescending { it.right }
        ).firstOrNull()?.index
    }

    /**
     * Verifies whether WeChat actually consumed the outgoing text after clicking/tapping Send.
     * Requires both the EditText text to be cleared (or no longer equal to messageText)
     * AND the Send button next to the input box to disappear (swapped back to '+').
     */
    fun isReplyCommitted(
        nodes: List<NodeSnapshot>,
        messageText: String,
        displayWidth: Int = DISPLAY_WIDTH,
        displayHeight: Int = DISPLAY_HEIGHT,
    ): Boolean {
        val inputIdx = findMessageInputIndex(nodes, displayHeight, displayWidth) ?: return false
        val inputNode = nodes[inputIdx]
        val currentText = inputNode.text.orEmpty()
        val sendIdx = findSendButtonIndex(nodes, displayWidth, displayHeight, inputNode)
        val inputCleared = currentText.isEmpty() || currentText != messageText
        return inputCleared && sendIdx == null
    }

    /**
     * Decides whether the notification should attach a Shizuku inline reply action.
     * Real WeChat actions always take precedence when present.
     */
    fun shouldAttachShizukuReply(
        replyEnabled: Boolean,
        shizukuReplyEnabled: Boolean,
        hasRealReply: Boolean,
        learnedMainUser: String?,
        shizukuReady: Boolean,
    ): Boolean = replyEnabled &&
        shizukuReplyEnabled &&
        !hasRealReply &&
        !learnedMainUser.isNullOrBlank() &&
        shizukuReady
}
