// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ChatContextModelTest {
    @Test fun versionTagsDoNotAdmitInternationalEmailAddressesOrHosts() {
        for (address in listOf(
            "张三@example.com", "alice@例子.中国", "小明@示例.公司", "vendor/用户@xn--fsq.example",
            "alice@localhost", "user@127.0.0.1:8080", "model@v2.org", "vendor/a@b.中国:free",
        )) assertNull(chatModelLabel(address, "Provider"), address)
        for (id in listOf("厂商/模型@v1.0", "vendor/model@1.2.3-rc1", "model@20240620:free", "model@latest")) {
            assertEquals("$id · Provider", chatModelLabel(id, "Provider"), id)
        }
    }

    @Test fun acceptsModelNamespacesAndWithholdsUnsafeLabels() {
        assertEquals("vendor/model-v2:free · 默认服务", chatModelLabel("vendor/model-v2:free", "默认服务"))
        assertEquals("Model", chatModelLabel("Model", "model"))
        for (legitimate in listOf(
            "claude-3-5-sonnet-20241022-extended-thinking",
            "DeepSeek-R1-Distill-Llama-70B-FP8-Dynamic",
            "gemini-2-5-pro-experimental-03-25-preview",
            "anthropic/claude-3-5-sonnet@20240620",
            "publishers/anthropic/models/claude-3-5-sonnet@20240620",
            "claude-3-7-sonnet@20250219",
            "claude-3-5-sonnet@20240620:free",
            "asia-east-1-gemini-pro",
            "aiza-chat-model-v1",
            "eyjafjallajokull-v1",
            "model@v1.0",
        )) {
            assertEquals("$legitimate · Provider", chatModelLabel(legitimate, "Provider"), legitimate)
        }
        assertEquals("gemini-2.5-pro · Asia-Pacific-Gateway", chatModelLabel("gemini-2.5-pro", "Asia-Pacific-Gateway"))
        for (unsafe in listOf("/data/private", "../path", "file:///secret", "C:/folder", "https://example.invalid",
            "Bearer fake", "sk-" + "a".repeat(20), "other\nlabel", "label\u202eoverride", "x".repeat(159),
            "AIzaSyDummyKey12345678901234567890", "provider AIzaSy-1234_5678", "prefix_AIzaSyDummy1234",
            "ASIA1234567890ABCDEF", "AKIAIOSFODNN7EXAMPLE",
            "ghp_1234567890abcdef1234567890abcdef",
            "eyJhbGciOiJIUzI1NiJ9.payload", "0123456789abcdef0123456789abcdef01234567",
            "user:pass@host", "alice@example.com", "alice@example.com (prod)", "alice@example.com:8080",
            "contact alice@example.com", "alice@internal-host/private-model", "user@127.0.0.1:8080",
            "foo @ bar", "foo @example.com", "@20240620", "model@", "a@b@c")) {
            assertNull(chatModelLabel(unsafe, "Name"), unsafe)
            assertEquals("safe", chatModelLabel("safe", unsafe), unsafe)
        }
    }
}
