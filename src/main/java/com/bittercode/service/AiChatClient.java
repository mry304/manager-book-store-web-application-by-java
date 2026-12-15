package com.bittercode.service;

import java.util.List;

import com.bittercode.model.AiChatResult;
import com.bittercode.model.AiException;
import com.bittercode.model.AiMessage;

/**
 * Interface trừu tượng gọi API chat completions của mô hình AI.
 */
public interface AiChatClient {

    AiChatResult chat(List<AiMessage> messages) throws AiException;
}
