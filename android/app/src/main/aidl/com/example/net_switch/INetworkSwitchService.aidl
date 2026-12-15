package com.example.net_switch;

interface INetworkSwitchService {
    String getAllowedNetworkTypes(int slotIndex);
    boolean setAllowedNetworkTypes(int slotIndex, String binaryBitmask);
    void destroy();
}
