package com.example.net_switch;

// Shizuku UserService interface.
// destroy() MUST use transaction code 16777114 – Shizuku calls it to stop the service.
// Results are ShellRunner.Output encoded as "exit\0stdout\0stderr".
interface INetworkSwitchService {
    void destroy() = 16777114;
    String getAllowedNetworkTypes(int slotIndex) = 1;
    String setAllowedNetworkTypes(int slotIndex, String binaryBitmask) = 2;
    int getUid() = 3;
}
