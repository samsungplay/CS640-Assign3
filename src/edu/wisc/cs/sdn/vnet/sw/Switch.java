package edu.wisc.cs.sdn.vnet.sw;

import net.floodlightcontroller.packet.Ethernet;
import edu.wisc.cs.sdn.vnet.Device;
import edu.wisc.cs.sdn.vnet.DumpFile;
import edu.wisc.cs.sdn.vnet.Iface;
import net.floodlightcontroller.packet.MACAddress;
import java.util.*;

/**
 * @author Aaron Gember-Jacobson
 */
public class Switch extends Device {
    /**
     * Creates a router for a specific host.
     *
     * @param host hostname for the router
     */
    public Switch(String host, DumpFile logfile) {
        super(host, logfile);
    }

    // maps mac => iface
    Map<Long, Iface> macTable = new HashMap<>();
    // maps mac => last seen timestamp in miliseconds
    Map<Long, Long> lastSeenMap = new HashMap<>();

    /**
     * Handle an Ethernet packet received on a specific interface.
     *
     * @param etherPacket the Ethernet packet that was received
     * @param inIface     the interface on which the packet was received
     */
    public void handlePacket(Ethernet etherPacket, Iface inIface) {
        System.out.println("*** -> Received packet: " +
                etherPacket.toString().replace("\n", "\n\t"));

        /********************************************************************/
        /* TODO: Handle packets                                             */
        MACAddress sourceMac = etherPacket.getSourceMAC();
        MACAddress destinationMac = etherPacket.getDestinationMAC();

        long now = System.currentTimeMillis();
        // update timestamp for incoming packet
        lastSeenMap.put(sourceMac.toLong(), now);
        // lazily delete expired entries
        Iterator<Map.Entry<Long, Long>> lastSeenMapIterator = lastSeenMap.entrySet().iterator();
        while (lastSeenMapIterator.hasNext()) {
            Map.Entry<Long, Long> entry = lastSeenMapIterator.next();
            // 15 seconds have passed
            if (now - entry.getValue() > 15 * 1000) {
                lastSeenMapIterator.remove();
                macTable.remove(entry.getKey());
            }
        }



        // learn mapping from source MAC
        macTable.put(sourceMac.toLong(), inIface);
        // find existing mapping
        Iface receiverIface = macTable.get(destinationMac.toLong());

        if (receiverIface == null) {
            // no receiver mapping found, so broadcast
            for (Iface iface : interfaces.values()) {
                // do not self-broadcast
                if (iface == inIface) {
                    continue;
                }
                sendPacket(etherPacket, iface);
            }
	    System.out.println("Broadcasted");
        } else if(receiverIface != inIface){
            // receiver mapping found, and is not self-loopback, so send directly to receiver
            sendPacket(etherPacket, receiverIface);
            System.out.println("Unicasted");
        }


        /********************************************************************/
    }
}
