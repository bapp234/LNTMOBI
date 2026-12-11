package com.lnt.mobi.boost;

interface IShellExecutor {
    String exec(in String[] cmd) = 1;
    void destroy() = 16777114;
}
