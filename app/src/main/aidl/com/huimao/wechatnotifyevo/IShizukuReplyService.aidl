package com.huimao.wechatnotifyevo;

interface IShizukuReplyService {
    int getUid();
    String probeVirtualDisplay();
    String sendWeChatReply(String mainUser, String expectedTitle, String messageText, long timeoutMs);
    void destroy();
}
