package app.treasure.device.api;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.jboss.resteasy.reactive.RestForm;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import app.treasure.device.domain.Device;
import app.treasure.device.domain.DeviceHistory;
import app.treasure.device.filter.DeviceSearch;
import app.treasure.device.repository.DeviceHistoryRepository;
import app.treasure.device.repository.DeviceRepository;
import app.treasure.device.service.DeviceAssignmentService;
import app.treasure.device.service.DeviceService;
import app.treasure.device.service.DeviceService.DeviceData;
import app.treasure.device.service.DeviceValidationException;
import app.treasure.member.domain.Member;
import app.treasure.member.repository.MemberRepository;
import app.treasure.shared.repository.TagRepository;
import app.treasure.shared.security.Roles;
import app.treasure.shared.util.FlashKeys;
import app.treasure.shared.util.LocalPath;
import app.treasure.shared.util.Pager;
import io.quarkiverse.renarde.Controller;
import io.quarkus.hibernate.orm.panache.PanacheQuery;
import io.quarkus.panache.common.Page;
import io.quarkus.qute.CheckedTemplate;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.UriInfo;

@Authenticated
@Path("/devices")
public class DeviceResource extends Controller
{

	private static final Logger LOG = LoggerFactory.getLogger(DeviceResource.class);

	@Inject
	DeviceRepository deviceRepository;

	@Inject
	DeviceHistoryRepository deviceHistoryRepository;

	@Inject
	SecurityIdentity securityIdentity;

	@Inject
	MemberRepository memberRepository;

	@Inject
	TagRepository tagRepository;

	@Inject
	DeviceAssignmentService assignmentService;

	@Inject
	DeviceService deviceService;

	@CheckedTemplate
	public static class Templates
	{
		private Templates()
		{
		}

		public static native TemplateInstance index(List<Device> devices, List<Member> members, Pager pager);

		public static native TemplateInstance index$row(Device device, List<Member> members);

		public static native TemplateInstance create(Device device, List<String> groups);

		public static native TemplateInstance edit(Device device, List<String> groups, List<DeviceHistory> history);
	}

	/**
	 * Groups offered in the device form: every group ever saved (kept in the
	 * Tag table) plus any group still present on a device, so data written
	 * before the registry existed shows up too. Groups are shared by everyone.
	 */
	private List<String> loadKnownGroups()
	{
		Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		tagRepository.listAll().forEach(tag -> names.add(tag.getName()));
		names.addAll(deviceRepository.findDistinctGroups());
		return new ArrayList<>(names);
	}

	private static final String INVALID_DATES = "device.flash.invalidDates";

	/** The two typed form fields; blank means "not recorded". */
	private record DateFields(LocalDate purchasedOn, Integer modelYear)
	{
	}

	/**
	 * Reads the date input (ISO yyyy-MM-dd) and the year input of the form.
	 * Returns null when a value cannot be read, so the caller can show an
	 * error.
	 */
	private DateFields parseDateFields(String deviceAge, String deviceModelDate)
	{
		try
		{
			LocalDate purchasedOn = deviceAge == null || deviceAge.isBlank() ? null : LocalDate.parse(deviceAge.trim());
			Integer modelYear = deviceModelDate == null || deviceModelDate.isBlank() ? null
				: Integer.valueOf(deviceModelDate.trim());
			return new DateFields(purchasedOn, modelYear);
		}
		catch (DateTimeParseException | NumberFormatException e)
		{
			return null;
		}
	}

	private Member currentMember()
	{
		String username = securityIdentity.getPrincipal().getName();
		return memberRepository.findByUsername(username);
	}

	@GET
	@Path("")
	public TemplateInstance index(
		@QueryParam("name") List<String> names,
		@QueryParam("status") List<String> statuses,
		@QueryParam("assignedTo") List<String> assignedTo,
		@QueryParam("serial") List<String> serials,
		@QueryParam("group") List<String> groups,
		@QueryParam("model") List<String> models,
		@QueryParam("damage") List<String> damages,
		@QueryParam("company") List<String> companys,
		@QueryParam("deviceNumber") List<String> numbers,
		@QueryParam("deviceProzessor") List<String> prozessors,
		@QueryParam("deviceHDDStorage") List<String> hddStorages,
		@QueryParam("deviceRAM") List<String> rams,
		@QueryParam("deviceModelDate") List<String> modelDates,
		@QueryParam(Pager.PARAM) Integer page,
		@Context UriInfo uriInfo)
	{
		DeviceSearch search = new DeviceSearch(normalize(names), normalize(statuses), normalize(assignedTo),
			normalize(serials), normalize(groups), normalize(models), normalize(damages), normalize(companys),
			normalize(numbers), normalize(prozessors), normalize(hddStorages), normalize(rams),
			normalize(modelDates));

		PanacheQuery<Device> query = deviceRepository.search(search);
		Pager pager = Pager.of(page, query.count(), uriInfo);
		List<Device> devices = query.page(Page.of(pager.index(), Pager.PAGE_SIZE)).list();

		return Templates.index(devices, memberRepository.listActiveByName(), pager);
	}

	private List<String> normalize(List<String> in)
	{
		if (in == null) return List.of();
		return in.stream()
			.map(s -> s == null ? "" : s.trim())
			.filter(s -> !s.isBlank())
			.toList();
	}

	@GET
	@Path("/new")
	@RolesAllowed(Roles.ADMIN)
	public TemplateInstance create()
	{
		return Templates.create(new Device(), loadKnownGroups());
	}

	@GET
	@Path("/{id}/edit")
	public TemplateInstance edit(@PathParam("id") Long id)
	{
		Device device = deviceRepository.findById(id);
		if (device == null)
		{
			throw new NotFoundException();
		}
		List<DeviceHistory> history = deviceHistoryRepository.forDevice(id);
		return Templates.edit(device, loadKnownGroups(), history);
	}

	@POST
	@RolesAllowed(Roles.ADMIN)
	@Path("/create")
	@Transactional
	public void save(
		@RestForm String deviceName,
		@RestForm String deviceSerialNumber,
		@RestForm String group,
		@RestForm String deviceModel,
		@RestForm String extraInfo,
		@RestForm String deviceDamage,
		@RestForm String deviceAge,
		@RestForm String regCompany,
		@RestForm String deviceNumber,
		@RestForm String deviceProzessor,
		@RestForm String deviceHDDStorage,
		@RestForm String deviceRAM,
		@RestForm String deviceModelDate,
		@RestForm String deviceLocation)
	{
		DateFields dates = parseDateFields(deviceAge, deviceModelDate);
		if (dates == null)
		{
			flash(FlashKeys.ERROR, i18n.getMessage(INVALID_DATES));
			seeOther("/devices/new");
			return;
		}
		DeviceData data = new DeviceData(deviceName, deviceSerialNumber, deviceNumber, group, deviceModel,
			deviceProzessor, deviceRAM, deviceHDDStorage, dates.modelYear(), dates.purchasedOn(), regCompany,
			deviceDamage, deviceLocation, extraInfo);
		Device device;
		try
		{
			device = deviceService.create(data, currentMember());
		}
		catch (DeviceValidationException e)
		{
			flash(FlashKeys.ERROR, i18n.formatMessage(e.getKey(), e.getArgs()));
			seeOther("/devices/new");
			return;
		}
		flash(FlashKeys.SUCCESS, i18n.formatMessage("device.flash.created", device.getDeviceName()));
		seeOther("/devices");
	}

	@POST
	@RolesAllowed(Roles.ADMIN)
	@Path("/{id}/update")
	@Transactional
	public void update(
		@PathParam("id") Long id,
		@RestForm String deviceName,
		@RestForm String deviceSerialNumber,
		@RestForm String group,
		@RestForm String deviceModel,
		@RestForm String extraInfo,
		@RestForm String deviceDamage,
		@RestForm String deviceAge,
		@RestForm String regCompany,
		@RestForm String deviceNumber,
		@RestForm String deviceProzessor,
		@RestForm String deviceHDDStorage,
		@RestForm String deviceRAM,
		@RestForm String deviceModelDate,
		@RestForm String deviceLocation,
		@RestForm String pickupTime)
	{
		DateFields dates = parseDateFields(deviceAge, deviceModelDate);
		if (dates == null)
		{
			flash(FlashKeys.ERROR, i18n.getMessage(INVALID_DATES));
			seeOther("/devices/" + id + "/edit");
			return;
		}

		Device device = deviceRepository.findById(id);
		if (device == null)
		{
			throw new NotFoundException();
		}
		// the form has the field only while somebody holds the device
		LocalDateTime pickedUpAt = null;
		if (device.getAssignedTo() != null && pickupTime != null && !pickupTime.isBlank())
		{
			try
			{
				pickedUpAt = LocalDateTime.parse(pickupTime.trim());
			}
			catch (DateTimeParseException e)
			{
				flash(FlashKeys.ERROR, i18n.getMessage("device.flash.invalidPickupTime"));
				seeOther("/devices/" + id + "/edit");
				return;
			}
		}
		DeviceData data = new DeviceData(deviceName, deviceSerialNumber, deviceNumber, group, deviceModel,
			deviceProzessor, deviceRAM, deviceHDDStorage, dates.modelYear(), dates.purchasedOn(), regCompany,
			deviceDamage, deviceLocation, extraInfo);
		try
		{
			Member actor = currentMember();
			if (pickedUpAt != null)
			{
				// checked first, so a refused time saves nothing
				assignmentService.checkPickupTime(pickedUpAt);
			}
			deviceService.update(device, data, actor);
			if (pickedUpAt != null && assignmentService.changePickupTime(device, pickedUpAt, actor))
			{
				LOG.info("Pickup time of device {} set to {}", id, pickedUpAt);
			}
		}
		catch (DeviceValidationException e)
		{
			flash(FlashKeys.ERROR, i18n.formatMessage(e.getKey(), e.getArgs()));
			seeOther("/devices/" + id + "/edit");
			return;
		}
		flash(FlashKeys.SUCCESS, i18n.formatMessage("device.flash.saved", device.getDeviceName()));
		seeOther("/devices");
	}

	@POST
	@RolesAllowed(Roles.ADMIN)
	@Path("/{id}/delete")
	@Transactional
	public void delete(
		@PathParam("id") Long id,
		@RestForm String redirectUrl)
	{
		Device device = deviceRepository.findById(id);
		if (device == null)
		{
			flash(FlashKeys.ERROR, i18n.getMessage("device.flash.gone"));
		}
		else
		{
			String name = device.getDeviceName();
			deviceRepository.delete(device);
			LOG.info("Deleted device: {} (id={})", name, id);
			flash(FlashKeys.SUCCESS, i18n.formatMessage("device.flash.deleted", name));
		}
		seeOther(safeRedirect(redirectUrl));
	}

	@POST
	@RolesAllowed(Roles.ADMIN)
	@Path("/delete-many")
	@Transactional
	public void deleteMany(
		@RestForm String ids,
		@RestForm String redirectUrl)
	{
		int deleted = 0;
		for (Long id : parseIds(ids))
		{
			Device device = deviceRepository.findById(id);
			if (device != null)
			{
				deviceRepository.delete(device);
				deleted++;
			}
		}
		LOG.info("Deleted {} devices", deleted);
		flash(FlashKeys.SUCCESS, i18n.formatMessage(counted("device.flash.deletedCount", deleted), deleted));
		seeOther(safeRedirect(redirectUrl));
	}

	@POST
	@RolesAllowed(Roles.ADMIN)
	@Path("/assign-many")
	@Transactional
	public void assignMany(
		@RestForm String ids,
		@RestForm String assignedTo,
		@RestForm String redirectUrl)
	{
		Member member = memberRepository.findByUsername(assignedTo);
		if (member == null)
		{
			flash(FlashKeys.ERROR, i18n.getMessage("device.flash.noMember"));
			seeOther(safeRedirect(redirectUrl));
			return;
		}

		Member actor = currentMember();
		int assigned = 0;

		try
		{
			for (Long id : parseIds(ids))
			{
				Device device = deviceRepository.findById(id);
				if (device != null && assignmentService.assign(device, member, actor))
				{
					assigned++;
				}
			}
		}
		catch (DeviceValidationException e)
		{
			// a deactivated member: the first device already refuses, so
			// nothing was assigned
			LOG.warn("Refused to assign devices to {}: {}", member.getUserName(), e.getMessage());
			flash(FlashKeys.ERROR, i18n.formatMessage(e.getKey(), e.getArgs()));
			seeOther(safeRedirect(redirectUrl));
			return;
		}
		LOG.info("Assigned {} devices to {}", assigned, member.getUserName());
		flash(FlashKeys.SUCCESS,
			i18n.formatMessage(counted("device.flash.assigned", assigned), assigned, member.getDisplayName()));
		seeOther(safeRedirect(redirectUrl));
	}

	@POST
	@RolesAllowed(Roles.ADMIN)
	@Path("/unassign-many")
	@Transactional
	public void unassignMany(
		@RestForm String ids,
		@RestForm String redirectUrl)
	{
		Member actor = currentMember();
		int unassigned = 0;

		for (Long id : parseIds(ids))
		{
			Device device = deviceRepository.findById(id);
			if (device == null) continue;

			String oldBooked = device.getBookedName();
			if (assignmentService.unassign(device, actor))
			{
				unassigned++;
				LOG.info("Unassigned device {} from member {}", id, oldBooked);
			}
		}
		flash(FlashKeys.SUCCESS, i18n.formatMessage(counted("device.flash.unassigned", unassigned), unassigned));
		seeOther(safeRedirect(redirectUrl));
	}

	@POST
	@RolesAllowed(Roles.ADMIN)
	@Path("/{id}/assign")
	@Transactional
	public TemplateInstance assign(
		@PathParam("id") Long id,
		@RestForm String assignedTo)
	{
		Device device = deviceRepository.findById(id);
		if (device == null)
		{
			throw new NotFoundException();
		}
		Member member = memberRepository.findByUsername(assignedTo);
		if (member == null)
		{
			LOG.warn("Refused to assign device {} to unknown member '{}'", id, assignedTo);
			throw new BadRequestException("Unknown member: " + assignedTo);
		}

		try
		{
			if (assignmentService.assign(device, member, currentMember()))
			{
				LOG.info("Device {} assigned to {}", id, member.getUserName());
			}
		}
		catch (DeviceValidationException e)
		{
			LOG.warn("Refused to assign device {} to {}: {}", id, member.getUserName(), e.getMessage());
			throw new BadRequestException(e.getMessage());
		}

		return Templates.index$row(device, memberRepository.listActiveByName());
	}

	@POST
	@RolesAllowed(Roles.ADMIN)
	@Path("/{id}/unassign")
	@Transactional
	public TemplateInstance unassign(@PathParam("id") Long id)
	{
		Device device = deviceRepository.findById(id);
		if (device == null)
		{
			throw new NotFoundException();
		}

		String oldBooked = device.getBookedName();
		if (assignmentService.unassign(device, currentMember()))
		{
			LOG.info("Unassigned device {} from member {}", id, oldBooked);
		}

		return Templates.index$row(device, memberRepository.listActiveByName());
	}

	/** The singular or plural variant of a message key that counts devices. */
	private static String counted(String key, int count)
	{
		return key + (count == 1 ? ".one" : ".many");
	}

	private String safeRedirect(String redirectUrl)
	{
		return LocalPath.orElse(redirectUrl, "/devices");
	}

	/**
	 * The ids of a bulk form ("3,17,42"). Anything that is not a number is
	 * skipped, so a tampered request cannot turn into a server error.
	 */
	private List<Long> parseIds(String idsCsv)
	{
		if (idsCsv == null || idsCsv.isBlank())
		{
			return Collections.emptyList();
		}
		return Arrays.stream(idsCsv.split(","))
			.map(String::trim)
			.filter(s -> s.matches("\\d{1,18}"))
			.map(Long::valueOf)
			.distinct()
			.toList();
	}

}
