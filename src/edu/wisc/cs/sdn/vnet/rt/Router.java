package edu.wisc.cs.sdn.vnet.rt;

import edu.wisc.cs.sdn.vnet.Device;
import edu.wisc.cs.sdn.vnet.DumpFile;
import edu.wisc.cs.sdn.vnet.Iface;

import net.floodlightcontroller.packet.Ethernet;
import net.floodlightcontroller.packet.IPv4;

import net.floodlightcontroller.packet.RIPv2;
import net.floodlightcontroller.packet.RIPv2Entry;
import net.floodlightcontroller.packet.UDP;

/**
 * @author Aaron Gember-Jacobson and Anubhavnidhi Abhashkumar
 */
public class Router extends Device {
	/** Routing table for the router */
	private RouteTable routeTable;

	/** ARP cache for the router */
	private ArpCache arpCache;

	/**
	 * Creates a router for a specific host.
	 * 
	 * @param host hostname for the router
	 */
	public Router(String host, DumpFile logfile) {
		super(host, logfile);
		this.routeTable = new RouteTable();
		this.arpCache = new ArpCache();

	}

	/**
	 * @return routing table for the router
	 */
	public RouteTable getRouteTable() {
		return this.routeTable;
	}

	/**
	 * Load a new routing table from a file.
	 * 
	 * @param routeTableFile the name of the file containing the routing table
	 */
	public void loadRouteTable(String routeTableFile) {
		if (!routeTable.load(routeTableFile, this)) {
			System.err.println("Error setting up routing table from file "
					+ routeTableFile);
			System.exit(1);
		}

		System.out.println("Loaded static route table");
		System.out.println("-------------------------------------------------");
		System.out.print(this.routeTable.toString());
		System.out.println("-------------------------------------------------");

		System.out.println("Router interfaces:");

		for (Iface i : this.interfaces.values())
			System.out.println(" " + i.getName());

		System.out.println("geti=" + this.getInterface("eth2"));
	}

	/**
	 * Load a new ARP cache from a file.
	 * 
	 * @param arpCacheFile the name of the file containing the ARP cache
	 */
	public void loadArpCache(String arpCacheFile) {
		if (!arpCache.load(arpCacheFile)) {
			System.err.println("Error setting up ARP cache from file "
					+ arpCacheFile);
			System.exit(1);
		}

		System.out.println("Loaded static ARP cache");
		System.out.println("----------------------------------");
		System.out.print(this.arpCache.toString());
		System.out.println("----------------------------------");
	}

	private RIPv2 getRIPPacket(Ethernet packet) {
		if (packet.getEtherType() != Ethernet.TYPE_IPv4) {
			return null;
		}
		IPv4 ipv4Packet = (IPv4) packet.getPayload();

		if (ipv4Packet.getProtocol() != IPv4.PROTOCOL_UDP) {
			return null;
		}

		UDP udpPacket = (UDP) ipv4Packet.getPayload();

		if (udpPacket != null && udpPacket.getDestinationPort() == UDP.RIP_PORT) {
			System.out.println("UDP dst port = " + udpPacket.getDestinationPort());
			return (RIPv2) udpPacket.getPayload();
		}

		return null;

	}

	private void handleRIPPacket(Ethernet requestPacket, RIPv2 packet, Iface inIface) {
		System.out.println("RIP packet received on " + inIface.getName());
		System.out.println("RIP command = " + packet.getCommand());

		if (packet.getCommand() == RIPv2.COMMAND_REQUEST) {
			Ethernet responsePacket = buildRIPResponsePacket(requestPacket, inIface);
			sendPacket(responsePacket, inIface);

		} else if (packet.getCommand() == RIPv2.COMMAND_RESPONSE) {
			processRIPResponse(requestPacket, packet, inIface);
		}
	}

	private void processRIPResponse(Ethernet etherPacket, RIPv2 ripPacket, Iface iface) {
		IPv4 ipPacket = (IPv4) etherPacket.getPayload();
		int neighborIp = ipPacket.getSourceAddress();

		for (RIPv2Entry ripEntry : ripPacket.getEntries()) {
			int dstIp = ripEntry.getAddress();
			int maskIp = ripEntry.getSubnetMask();
			int newMetric = ripEntry.getMetric() + 1;

			if (newMetric > 16) {
				newMetric = 16;
			}

			RouteEntry existingEntry = this.routeTable.find(dstIp, maskIp);

			if (existingEntry == null) {
				if (newMetric < 16) {
					RouteEntry newEntry = this.routeTable.insert(dstIp, neighborIp, maskIp, iface);
					newEntry.setMetric(newMetric);
					newEntry.setLastUpdateTime(System.currentTimeMillis());
					newEntry.setImmediateNeighbor(false);
				}
			} else {
				if (existingEntry.isImmediateNeighbor()) {
					continue;
				}

				if (existingEntry.getGatewayAddress() == neighborIp) {
					if (newMetric >= 16) {
						this.routeTable.remove(dstIp, maskIp);
					} else {
						existingEntry.setGatewayAddress(neighborIp);
						existingEntry.setInterface(iface);
						existingEntry.setMetric(newMetric);
						existingEntry.setLastUpdateTime(System.currentTimeMillis());
					}
				} else if (newMetric < existingEntry.getMetric() && newMetric < 16) {
					existingEntry.setGatewayAddress(neighborIp);
					existingEntry.setInterface(iface);
					existingEntry.setMetric(newMetric);
					existingEntry.setLastUpdateTime(System.currentTimeMillis());
				}
			}
		}
		System.out.println("Current route table:");
		System.out.println(this.routeTable.toString());
	}

	private Ethernet buildRIPResponsePacket(Ethernet requestPacket, Iface iface) {
		RIPv2 ripPacket = new RIPv2();
		ripPacket.setCommand(RIPv2.COMMAND_RESPONSE);

		for (RouteEntry entry : this.routeTable.getEntries()) {
			RIPv2Entry ripEntry = new RIPv2Entry(
					entry.getDestinationAddress(),
					entry.getMaskAddress(),
					entry.getMetric());
			ripPacket.addEntry(ripEntry);
		}

		UDP udpPacket = new UDP();
		udpPacket.setSourcePort(UDP.RIP_PORT);
		udpPacket.setDestinationPort(UDP.RIP_PORT);
		udpPacket.setPayload(ripPacket);

		IPv4 ipPacket = new IPv4();
		ipPacket.setProtocol(IPv4.PROTOCOL_UDP);
		ipPacket.setSourceAddress(iface.getIpAddress());
		ipPacket.setTtl((byte) 64);
		ipPacket.setPayload(udpPacket);

		Ethernet etherPacket = new Ethernet();
		etherPacket.setEtherType(Ethernet.TYPE_IPv4);
		etherPacket.setSourceMACAddress(iface.getMacAddress().toBytes());
		etherPacket.setPayload(ipPacket);

		if (requestPacket == null) {
			ipPacket.setDestinationAddress("224.0.0.9");
			etherPacket.setDestinationMACAddress("FF:FF:FF:FF:FF:FF");
		} else {
			IPv4 requestIpPacket = (IPv4) requestPacket.getPayload();
			ipPacket.setDestinationAddress(requestIpPacket.getSourceAddress());
			etherPacket.setDestinationMACAddress(requestPacket.getSourceMACAddress());
		}

		return etherPacket;
	}

	private void broadcastRIPResponse() {
		System.out.println("Broadcasting unsolicited RIP response");
		for (Iface iface : this.interfaces.values()) {
			Ethernet responsePacket = buildRIPResponsePacket(null, iface);
			sendPacket(responsePacket, iface);
		}
	}

	private void initPeriodicallyBroadcastRIPResponse() {
		Thread thread = new Thread(() -> {
			while (true) {

				try {
					Thread.sleep(10 * 1000);
				} catch (InterruptedException e) {
					break;
				}
				broadcastRIPResponse();

			}
		});

		thread.start();
	}

	private void initPeriodicallyCleanup() {
		Thread thread = new Thread(() -> {
			while (true) {
				for (RouteEntry entry : routeTable.getStaleEntries(30 * 1000)) {
					routeTable.remove(entry.getDestinationAddress(), entry.getMaskAddress());
				}
				try {
					Thread.sleep(1000);
				} catch (InterruptedException e) {
					break;
				}
			}
		});
		thread.start();
	}

	/**
	 * Handle an Ethernet packet received on a specific interface.
	 * 
	 * @param etherPacket the Ethernet packet that was received
	 * @param inIface     the interface on which the packet was received
	 */
	public void handlePacket(Ethernet etherPacket, Iface inIface) {
		System.out.println("*** -> Received packet: " +
				etherPacket.toString().replace("\n", "\n\t"));

		RIPv2 ripPacket = getRIPPacket(etherPacket);

		if (ripPacket != null) {
			handleRIPPacket(etherPacket, ripPacket, inIface);
			return;
		}

		/********************************************************************/
		/* TODO: Handle packets */

		if (etherPacket.getEtherType() != Ethernet.TYPE_IPv4) {

			return;
		} else {
			IPv4 ipHeader = (IPv4) etherPacket.getPayload();
			short oldChecksum = ipHeader.getChecksum();

			ipHeader.resetChecksum();
			ipHeader.serialize();
			short newChecksum = ipHeader.getChecksum();
			if (oldChecksum != newChecksum) {

				return;
			}

			ipHeader.setTtl((byte) (ipHeader.getTtl() - 1));

			if (ipHeader.getTtl() == 0) {

				return;
			}

			ipHeader.resetChecksum();
			ipHeader.serialize();

			for (Iface iface : this.interfaces.values()) {
				if (ipHeader.getDestinationAddress() == iface.getIpAddress()) {

					return;
				}
			}

			RouteEntry entry = this.routeTable.lookup(ipHeader.getDestinationAddress());

			if (entry == null) {

				return;
			}

			if (this.routeTable.lookup(ipHeader.getDestinationAddress()).getInterface() == inIface) {
				return;
			}

			int nextHopIp = entry.getGatewayAddress();

			if (nextHopIp == 0) {
				nextHopIp = ipHeader.getDestinationAddress();
			}

			ArpEntry arpEntry = this.arpCache.lookup(nextHopIp);

			if (arpEntry == null || arpEntry.getMac() == null) {

				return;
			}

			etherPacket.setDestinationMACAddress(arpEntry.getMac().toBytes());

			Iface destIface = this.interfaces.get(entry.getInterface().getName());

			etherPacket.setSourceMACAddress(destIface.getMacAddress().toBytes());

			this.sendPacket(etherPacket, destIface);

		}

		/********************************************************************/
	}

	public void startRip() {

		for (Iface iface : this.interfaces.values()) {

			int subnetAddress = iface.getIpAddress() & iface.getSubnetMask();

			RouteEntry entry = this.routeTable.insert(subnetAddress, 0, iface.getSubnetMask(), iface);
			entry.setImmediateNeighbor(true);
			entry.setLastUpdateTime(System.currentTimeMillis());
			entry.setMetric(1);

		}

		for (Iface iface : this.interfaces.values()) {

			sendRipRequest(iface);

		}

		initPeriodicallyBroadcastRIPResponse();
		initPeriodicallyCleanup();

	}

	private void sendRipRequest(Iface iface) {

		RIPv2 rip = new RIPv2();

		rip.setCommand(RIPv2.COMMAND_REQUEST);

		UDP udp = new UDP();

		udp.setSourcePort(UDP.RIP_PORT);
		udp.setDestinationPort(UDP.RIP_PORT);
		udp.setPayload(rip);

		IPv4 ip = new IPv4();

		ip.setTtl((byte) 64);
		ip.setProtocol(IPv4.PROTOCOL_UDP);
		ip.setSourceAddress(iface.getIpAddress());
		ip.setDestinationAddress("224.0.0.9");
		ip.setPayload(udp);

		Ethernet ethernet = new Ethernet();

		ethernet.setEtherType(Ethernet.TYPE_IPv4);
		ethernet.setSourceMACAddress(iface.getMacAddress().toBytes());
		ethernet.setDestinationMACAddress("FF:FF:FF:FF:FF:FF");
		ethernet.setPayload(ip);

		this.sendPacket(ethernet, iface);
	}
}
