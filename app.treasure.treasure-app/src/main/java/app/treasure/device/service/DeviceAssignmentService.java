package app.treasure.device.service;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

import app.treasure.device.domain.Device;
import app.treasure.device.repository.DeviceHistoryRepository;
import app.treasure.member.domain.Member;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Hands devices to members and takes them back. Holder, pickup time and the
 * history entry change together, so the web pages and the MCP tools behave the
 * same. Callers run inside a transaction.
 */
@ApplicationScoped
public class DeviceAssignmentService
{
	@Inject
	DeviceHistoryRepository deviceHistoryRepository;

	/**
	 * Assigns the device to the member; false when the member already holds it.
	 *
	 * @throws DeviceValidationException
	 *             if the member is deactivated
	 */
	public boolean assign(Device device, Member member, Member actor)
	{
		return assign(device, member, actor, null);
	}

	/**
	 * Assigns the device to the member as of the given pickup time, for a
	 * hand-over that is entered later; null means now. False when the member
	 * already holds it.
	 *
	 * @throws DeviceValidationException
	 *             if the member is deactivated or the pickup time lies in the
	 *             future
	 */
	public boolean assign(Device device, Member member, Member actor, LocalDateTime pickupTime)
	{
		if (member.equals(device.getAssignedTo()))
		{
			return false;
		}
		if (!member.isActive())
		{
			throw new DeviceValidationException("device.error.memberDeactivated", member.getDisplayName());
		}
		if (pickupTime != null)
		{
			checkPickupTime(pickupTime);
		}
		String oldBooked = device.getBookedName();
		String oldPickup = device.getPickupTime() != null ? device.getPickupTime().toString() : "";

		device.setAssignedTo(member);
		device.setPickupTime(pickupTime != null ? pickupTime : LocalDateTime.now());

		String notes = "pickupTime: " + oldPickup + " -> " + device.getPickupTime();
		deviceHistoryRepository.record(device, actor, "ASSIGNED", "assignedTo", n(oldBooked),
			n(device.getBookedName()), notes);
		return true;
	}

	/** Takes the device back; false when nobody holds it. */
	public boolean unassign(Device device, Member actor)
	{
		if (device.getAssignedTo() == null)
		{
			return false;
		}
		String oldBooked = device.getBookedName();
		String oldPickup = device.getPickupTime() != null ? device.getPickupTime().toString() : "";

		device.setAssignedTo(null);
		device.setPickupTime(null);

		String notes = "pickupTime: " + oldPickup + " -> ";
		deviceHistoryRepository.record(device, actor, "UNASSIGNED", "assignedTo", n(oldBooked), "", notes);
		return true;
	}

	/**
	 * Corrects when the holder picked the device up and records the change;
	 * false when that is already the pickup time. The form shows minutes, so a
	 * time that differs only in seconds counts as unchanged.
	 *
	 * @throws DeviceValidationException
	 *             if nobody holds the device or the time lies in the future
	 */
	public boolean changePickupTime(Device device, LocalDateTime pickupTime, Member actor)
	{
		if (device.getAssignedTo() == null)
		{
			throw new DeviceValidationException("device.error.pickupTimeNotAssigned");
		}
		checkPickupTime(pickupTime);
		LocalDateTime old = device.getPickupTime();
		if (old != null && old.truncatedTo(ChronoUnit.MINUTES).equals(pickupTime.truncatedTo(ChronoUnit.MINUTES)))
		{
			return false;
		}
		device.setPickupTime(pickupTime);
		deviceHistoryRepository.record(device, actor, "UPDATED", "pickupTime", old != null ? old.toString() : "",
			pickupTime.toString(), null);
		return true;
	}

	/**
	 * A pickup time cannot lie in the future. Public so a caller can check it
	 * before it saves anything else.
	 *
	 * @throws DeviceValidationException
	 *             if it does
	 */
	public void checkPickupTime(LocalDateTime pickupTime)
	{
		if (pickupTime.isAfter(LocalDateTime.now()))
		{
			throw new DeviceValidationException("device.error.pickupTimeFuture");
		}
	}

	private String n(String s)
	{
		return s == null ? "" : s;
	}
}
