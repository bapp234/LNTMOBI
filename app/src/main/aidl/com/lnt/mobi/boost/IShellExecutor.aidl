package com.lnt.mobi.boost;

interface IShellExecutor {
    String exec(in String[] cmd);
    void destroy() = 16777114;
}
