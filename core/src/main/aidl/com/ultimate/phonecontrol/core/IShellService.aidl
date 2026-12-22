package com.ultimate.phonecontrol.core;

interface IShellService {
    void destroy() = 16777114; // vaste transactiecode die Shizuku voorschrijft
    String exec(in String[] cmd) = 1;
}
