package com.zcode.remote.shell;

public class RemoteLinkTest {
    public static void main(String[] args) {
        String current = "https://zcode.z.ai/remote/v4?sid=test-device&mid=test-mid&name=TEST%20PC&app_version=4.1.2";
        String legacy = "https://zcode.z.ai/remote/v3?sid=test-device&hash=example&t=1";
        check(current, true);
        check(legacy, true);
        check("https://zcode.z.ai/remote/v4?sid=test-device", true);
        check("https://zcode.z.ai/remote/v4?mid=test-mid", false);
        check("https://zcode.z.ai/remote/v4?sid=", false);
        check("https://zcode.z.ai/remote/v4?sid=a&sid=b", false);
        check("http://zcode.z.ai/remote/v4?sid=a", false);
        check("https://notzcode.z.ai/remote/v4?sid=a", false);
        check("https://zcode.z.ai.example.com/remote/v4?sid=a", false);
        check("https://zcode.z.ai@other.example/remote/v4?sid=a", false);
        check("https://zcode.z.ai/login?sid=a", false);
        check("https://zcode.z.ai:8443/remote/v4?sid=a", false);
        if (!current.equals(RemoteLink.fromText("请打开：\n" + current + "\n"))) {
            throw new AssertionError("Shared URL was not preserved");
        }
        if (!current.equals(RemoteLink.fromText("https://example.com\n" + current))) {
            throw new AssertionError("Official URL was not found in shared text");
        }
        System.out.println("14 RemoteLink checks passed");
    }

    private static void check(String url, boolean expected) {
        if (RemoteLink.isValid(url) != expected) {
            throw new AssertionError("Unexpected validation result: " + url);
        }
    }
}
