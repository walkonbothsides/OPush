package com.coloros.mcs;

interface IEnableApp {
    void destroy() = 16777114;
    boolean enable(String packageName, int userId) = 1;
}
