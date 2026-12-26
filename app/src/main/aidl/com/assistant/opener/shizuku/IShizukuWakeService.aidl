package com.assistant.opener.shizuku;

interface IShizukuWakeService {
    void destroy() = 16777114;
    String execAllowlisted(in String[] argv) = 1;
    int getUid() = 2;
}
