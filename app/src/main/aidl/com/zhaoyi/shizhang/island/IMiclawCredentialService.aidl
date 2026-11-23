package com.zhaoyi.shizhang.island;

interface IMiclawCredentialService {
    String getSessionJson(boolean forceRefresh);
    void destroy();
}
