package app.treasure.device.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import app.treasure.device.domain.Device;
import app.treasure.device.domain.DeviceHistory;
import app.treasure.device.repository.DeviceHistoryRepository;
import app.treasure.device.repository.DeviceRepository;
import app.treasure.member.domain.Member;
import app.treasure.member.repository.MemberRepository;
import app.treasure.shared.repository.TagRepository;
import app.treasure.shared.security.Roles;
import app.treasure.shared.util.Pager;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

@QuarkusTest
class DeviceResourceTest
{
	@Inject
	DeviceRepository deviceRepository;

	@Inject
	DeviceHistoryRepository deviceHistoryRepository;

	@Inject
	MemberRepository memberRepository;

	@Inject
	TagRepository tagRepository;

	@Test
	@TestSecurity(user = "maria")
	void shouldOpenDeviceList()
	{
		given()
			.when().get("/devices")
			.then()
			.statusCode(200);
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldUnassignAllSelectedDevices()
	{
		Long assignedLaptop = createAssignedDevice("BulkLaptop", "maria");
		Long assignedPhone = createAssignedDevice("BulkPhone", "maria");

		try
		{
			postUnassignMany(assignedLaptop + "," + assignedPhone);

			assertUnassigned(assignedLaptop);
			assertUnassigned(assignedPhone);
		}
		finally
		{
			deleteDevices(assignedLaptop, assignedPhone);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldLeaveAlreadyUnassignedDeviceUntouched()
	{
		Long freeDevice = createFreeDevice("BulkFreeTablet");

		try
		{
			postUnassignMany(String.valueOf(freeDevice));

			Device device = findDevice(freeDevice);
			assertNull(device.getAssignedTo());
			assertEquals("available", device.getStatus());
			assertTrue(historyFor(freeDevice).isEmpty());
		}
		finally
		{
			deleteDevices(freeDevice);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldRecordUnassignHistoryWithPreviousHolder()
	{
		Long assignedDevice = createAssignedDevice("BulkHistoryLaptop", "maria");
		String previousHolder = findMember("maria").getDisplayName();

		try
		{
			postUnassignMany(String.valueOf(assignedDevice));

			List<DeviceHistory> history = historyFor(assignedDevice);
			assertEquals(1, history.size());

			DeviceHistory entry = history.get(0);
			assertEquals("UNASSIGNED", entry.getEventType());
			assertEquals("assignedTo", entry.getFieldName());
			assertEquals(previousHolder, entry.getOldValue());
			assertEquals("", entry.getNewValue());
			assertNotNull(entry.getActor());
		}
		finally
		{
			deleteDevices(assignedDevice);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldIgnoreUnknownIds()
	{
		postUnassignMany("999999999,");
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldRedirectInsteadOfFailingWhenBulkIdsAreNotNumbers()
	{
		// given
		String tamperedIds = "abc,12x,";

		// when
		Response response = postBulk("/devices/unassign-many", tamperedIds);

		// then
		response.then().statusCode(303);
	}

	@Test
	@TestSecurity(user = "maria")
	void shouldReturnNotFoundWhenEditingUnknownDevice()
	{
		// given
		long unknownId = 999_999_999L;

		// when
		Response response = given().when().get("/devices/" + unknownId + "/edit");

		// then
		response.then().statusCode(404);
	}

	@Test
	@TestSecurity(user = "maria")
	void shouldShowDeviceDetailsWhenUserIsNotAdmin()
	{
		// given
		Long device = createFreeDevice("ReadOnlyDetailsLaptop");
		try
		{
			// when
			Response response = given().when().get("/devices/" + device + "/edit");

			// then
			response.then().statusCode(200);
		}
		finally
		{
			deleteDevices(device);
		}
	}

	@Test
	@TestSecurity(user = "maria")
	void shouldForbidNewDeviceFormWhenUserIsNotAdmin()
	{
		// given
		// a reader is logged in, see @TestSecurity

		// when
		Response response = given().when().get("/devices/new");

		// then
		response.then().statusCode(403);
	}

	@Test
	@TestSecurity(user = "maria")
	void shouldForbidDeviceCreationWhenUserIsNotAdmin()
	{
		// given
		String name = "ReadOnlyCreatedLaptop";
		try
		{
			// when
			Response response = postCreate(name, "");

			// then
			response.then().statusCode(403);
		}
		finally
		{
			deleteDevicesNamed(name);
		}
	}

	@Test
	@TestSecurity(user = "maria")
	void shouldForbidUnassignWhenUserIsNotAdmin()
	{
		// given
		Long device = createAssignedDevice("ReadOnlyUnassignLaptop", "maria");
		try
		{
			// when
			Response response = postUnassign(device);

			// then
			response.then().statusCode(403);
		}
		finally
		{
			deleteDevices(device);
		}
	}

	@Test
	@TestSecurity(user = "maria")
	void shouldKeepDeviceAssignedWhenUserWhoIsNotAdminTriesToUnassign()
	{
		// given
		Long device = createAssignedDevice("ReadOnlyKeptLaptop", "maria");
		try
		{
			// when
			postUnassign(device);

			// then
			assertEquals("not available", findDevice(device).getStatus());
		}
		finally
		{
			deleteDevices(device);
		}
	}

	@Test
	@TestSecurity(user = "maria")
	void shouldHideNewDeviceButtonWhenUserIsNotAdmin()
	{
		// given
		// a reader is logged in, see @TestSecurity

		// when
		Response response = given().when().get("/devices");

		// then
		response.then().body(not(containsString("href=\"/devices/new\"")));
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldShowNewDeviceButtonWhenUserIsAdmin()
	{
		// given
		// an admin is logged in, see @TestSecurity

		// when
		Response response = given().when().get("/devices");

		// then
		response.then().body(containsString("href=\"/devices/new\""));
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldRejectAssignmentWhenMemberIsUnknown()
	{
		// given
		Long device = createFreeDevice("AssignGhostTablet");
		try
		{
			// when
			Response response = postAssign(device, "ghost-user-does-not-exist");

			// then
			response.then().statusCode(400);
		}
		finally
		{
			deleteDevices(device);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldLeaveDeviceAvailableWhenAssignmentToUnknownMemberIsRejected()
	{
		// given
		Long device = createFreeDevice("AssignGhostPhone");
		try
		{
			// when
			postAssign(device, "ghost-user-does-not-exist");

			// then
			assertUnassigned(device);
		}
		finally
		{
			deleteDevices(device);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldAssignDeviceWhenMemberExists()
	{
		// given
		Long device = createFreeDevice("AssignLaptop");
		Member maria = findMember("maria");
		try
		{
			// when
			postAssign(device, "maria");

			// then
			Device assigned = findDevice(device);
			assertEquals(maria.getId(), assigned.getAssignedTo().getId());
			assertEquals("not available", assigned.getStatus());
		}
		finally
		{
			deleteDevices(device);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldNotRecordHistoryWhenDeviceIsAssignedToTheSameMemberAgain()
	{
		// given
		Long device = createAssignedDevice("AssignTwiceLaptop", "maria");
		try
		{
			// when
			postAssign(device, "maria");

			// then
			assertTrue(historyFor(device).isEmpty());
		}
		finally
		{
			deleteDevices(device);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldCreateDeviceWhenNameUsesNonLatinLetters()
	{
		// given
		String name = "ノートパソコン Ökö";
		try
		{
			// when
			postCreate(name, "");

			// then
			assertNotNull(findDeviceByName(name));
		}
		finally
		{
			deleteDevicesNamed(name);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldStoreTrimmedGroupWhenCreatingDevice()
	{
		// given
		String name = "TrimGroupLaptop";
		try
		{
			// when
			postCreate(name, "  Trim Test Group  ");

			// then
			assertEquals("Trim Test Group", findDeviceByName(name).getGroup());
		}
		finally
		{
			deleteDevicesNamed(name);
			deleteTag("Trim Test Group");
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldStoreNoGroupWhenGroupIsBlank()
	{
		// given
		String name = "BlankGroupLaptop";
		try
		{
			// when
			postCreate(name, "   ");

			// then
			assertNull(findDeviceByName(name).getGroup());
		}
		finally
		{
			deleteDevicesNamed(name);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldStorePurchaseDateWhenCreatingDevice()
	{
		// given
		String name = "PurchaseDateLaptop";
		try
		{
			// when
			postCreate(Map.of("deviceName", name, "deviceAge", "2023-07-19"));

			// then
			assertEquals(LocalDate.of(2023, 7, 19), findDeviceByName(name).getDeviceAge());
		}
		finally
		{
			deleteDevicesNamed(name);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldStoreModelYearWhenCreatingDevice()
	{
		// given
		String name = "ModelYearLaptop";
		try
		{
			// when
			postCreate(Map.of("deviceName", name, "deviceModelDate", "2023"));

			// then
			assertEquals(2023, findDeviceByName(name).getDeviceModelDate());
		}
		finally
		{
			deleteDevicesNamed(name);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldRejectCreationWhenPurchaseDateIsNotADate()
	{
		// given
		String name = "BadDateLaptop";
		try
		{
			// when
			postCreate(Map.of("deviceName", name, "deviceAge", "yesterday"));

			// then
			assertNull(findDeviceByName(name));
		}
		finally
		{
			deleteDevicesNamed(name);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldSetCreatedOnWhenCreatingDevice()
	{
		// given
		String name = "CreatedOnLaptop";
		try
		{
			// when
			postCreate(name, "");

			// then
			assertNotNull(findDeviceByName(name).getCreatedOn());
		}
		finally
		{
			deleteDevicesNamed(name);
		}
	}

	private String csrfToken()
	{
		return given()
			.when().get("/devices")
			.then()
			.statusCode(200)
			.extract().cookie("csrf-token");
	}

	private Response postAssign(Long deviceId, String username)
	{
		String csrfToken = csrfToken();
		return given()
			.redirects().follow(false)
			.cookie("csrf-token", csrfToken)
			.formParam("csrf-token", csrfToken)
			.contentType("application/x-www-form-urlencoded; charset=UTF-8")
			.formParam("assignedTo", username)
			.when().post("/devices/" + deviceId + "/assign");
	}

	private Response postUnassign(Long deviceId)
	{
		String csrfToken = csrfToken();
		return given()
			.redirects().follow(false)
			.cookie("csrf-token", csrfToken)
			.formParam("csrf-token", csrfToken)
			.contentType("application/x-www-form-urlencoded; charset=UTF-8")
			.when().post("/devices/" + deviceId + "/unassign");
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldStorePickupTimeWhenEditFormSendsOne()
	{
		// given
		String name = "PickupSet" + UUID.randomUUID();
		Long deviceId = createAssignedDevice(name, "maria");
		try
		{
			// when
			postUpdate(deviceId, Map.of("deviceName", name, "pickupTime", "2026-03-15T09:30"));

			// then
			assertEquals(LocalDateTime.of(2026, 3, 15, 9, 30), findDevice(deviceId).getPickupTime());
		}
		finally
		{
			deleteDevices(deviceId);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldRecordNewPickupTimeInHistoryWhenEditFormChangesIt()
	{
		// given
		String name = "PickupHistory" + UUID.randomUUID();
		Long deviceId = createAssignedDevice(name, "maria");
		try
		{
			// when
			postUpdate(deviceId, Map.of("deviceName", name, "pickupTime", "2026-03-15T09:30"));

			// then
			DeviceHistory entry = historyFor(deviceId).get(0);
			assertEquals("UPDATED pickupTime 2026-03-15T09:30",
				entry.getEventType() + " " + entry.getFieldName() + " " + entry.getNewValue());
		}
		finally
		{
			deleteDevices(deviceId);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldRecordNothingWhenEditFormSendsThePickupTimeItShowed()
	{
		// given
		String name = "PickupSame" + UUID.randomUUID();
		Long deviceId = createAssignedDevice(name, "maria");
		String shown = findDevice(deviceId).getPickupTimeInput();
		try
		{
			// when
			postUpdate(deviceId, Map.of("deviceName", name, "pickupTime", shown));

			// then
			assertEquals(0, historyFor(deviceId).size());
		}
		finally
		{
			deleteDevices(deviceId);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldKeepPickupTimeWhenEditFormSendsOneInTheFuture()
	{
		// given
		String name = "PickupFuture" + UUID.randomUUID();
		Long deviceId = createAssignedDevice(name, "maria");
		LocalDateTime before = findDevice(deviceId).getPickupTime();
		try
		{
			// when
			postUpdate(deviceId, Map.of("deviceName", name, "pickupTime", "2999-01-01T00:00"));

			// then
			assertEquals(before, findDevice(deviceId).getPickupTime());
		}
		finally
		{
			deleteDevices(deviceId);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldLeaveDeviceWithoutPickupTimeWhenEditFormSendsOneForAvailableDevice()
	{
		// given
		String name = "PickupFree" + UUID.randomUUID();
		Long deviceId = createFreeDevice(name);
		try
		{
			// when
			postUpdate(deviceId, Map.of("deviceName", name, "pickupTime", "2026-03-15T09:30"));

			// then
			assertNull(findDevice(deviceId).getPickupTime());
		}
		finally
		{
			deleteDevices(deviceId);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldOfferPickupTimeFieldWhenEditedDeviceIsAssigned()
	{
		// given
		Long deviceId = createAssignedDevice("PickupField" + UUID.randomUUID(), "maria");
		try
		{
			// when
			Response response = given().when().get("/devices/" + deviceId + "/edit");

			// then
			response.then().body(containsString("name=\"pickupTime\" required"));
		}
		finally
		{
			deleteDevices(deviceId);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldOfferNoPickupTimeFieldWhenEditedDeviceIsAvailable()
	{
		// given
		Long deviceId = createFreeDevice("PickupNoField" + UUID.randomUUID());
		try
		{
			// when
			Response response = given().when().get("/devices/" + deviceId + "/edit");

			// then
			response.then().body(not(containsString("name=\"pickupTime\"")));
		}
		finally
		{
			deleteDevices(deviceId);
		}
	}

	private Response postUpdate(Long deviceId, Map<String, String> fields)
	{
		String csrfToken = csrfToken();
		return given()
			.redirects().follow(false)
			.cookie("csrf-token", csrfToken)
			.formParam("csrf-token", csrfToken)
			.contentType("application/x-www-form-urlencoded; charset=UTF-8")
			.formParams(fields)
			.when().post("/devices/" + deviceId + "/update");
	}

	private Response postCreate(String deviceName, String group)
	{
		return postCreate(Map.of("deviceName", deviceName, "group", group));
	}

	private Response postCreate(Map<String, String> fields)
	{
		String csrfToken = csrfToken();
		return given()
			.redirects().follow(false)
			.cookie("csrf-token", csrfToken)
			.formParam("csrf-token", csrfToken)
			.contentType("application/x-www-form-urlencoded; charset=UTF-8")
			.formParams(fields)
			.when().post("/devices/create");
	}

	@Transactional(TxType.REQUIRES_NEW)
	Device findDeviceByName(String name)
	{
		return deviceRepository.find("deviceName", name).firstResult();
	}

	@Transactional(TxType.REQUIRES_NEW)
	void deleteDevicesNamed(String name)
	{
		for (Device device : deviceRepository.list("deviceName", name))
		{
			deviceHistoryRepository.delete("device.id = ?1", device.id);
			deviceRepository.delete(device);
		}
	}

	@Transactional(TxType.REQUIRES_NEW)
	void deleteTag(String name)
	{
		tagRepository.delete("name", name);
	}

	private void postUnassignMany(String ids)
	{
		postBulk("/devices/unassign-many", ids).then().statusCode(303);
	}

	private Response postBulk(String path, String ids)
	{
		String csrfToken = csrfToken();
		return given()
			.redirects().follow(false)
			.cookie("csrf-token", csrfToken)
			.formParam("csrf-token", csrfToken)
			.formParam("ids", ids)
			.formParam("redirectUrl", "/devices")
			.when().post(path);
	}

	@Transactional(TxType.REQUIRES_NEW)
	Long createAssignedDevice(String name, String username)
	{
		Device device = new Device();
		device.setDeviceName(name);
		device.setPickupTime(LocalDateTime.now());
		device.setAssignedTo(memberRepository.findByUsername(username));
		deviceRepository.persist(device);
		return device.id;
	}

	@Transactional(TxType.REQUIRES_NEW)
	Long createFreeDevice(String name)
	{
		Device device = new Device();
		device.setDeviceName(name);
		deviceRepository.persist(device);
		return device.id;
	}

	@Transactional(TxType.REQUIRES_NEW)
	void deleteDevices(Long... ids)
	{
		for (Long id : ids)
		{
			deviceHistoryRepository.delete("device.id = ?1", id);
			deviceRepository.deleteById(id);
		}
	}

	@Transactional(TxType.REQUIRES_NEW)
	Device findDevice(Long id)
	{
		return deviceRepository.findById(id);
	}

	@Transactional(TxType.REQUIRES_NEW)
	Member findMember(String username)
	{
		return memberRepository.findByUsername(username);
	}

	@Transactional(TxType.REQUIRES_NEW)
	List<DeviceHistory> historyFor(Long deviceId)
	{
		return deviceHistoryRepository.forDevice(deviceId);
	}

	void assertUnassigned(Long deviceId)
	{
		Device device = findDevice(deviceId);
		assertNull(device.getAssignedTo());
		assertNull(device.getPickupTime());
		assertEquals("available", device.getStatus());
	}

	@Test
	@TestSecurity(user = "maria")
	void shouldShowRestOfListWhenSecondPageIsOpened()
	{
		// given
		String marker = "Paged" + UUID.randomUUID();
		List<Long> devices = createFreeDevices(marker, Pager.PAGE_SIZE + 1);
		try
		{
			// when
			Response response = given().queryParam("name", marker).queryParam("page", 2).when().get("/devices");

			// then
			response.then().body(containsString(marker + "-" + (Pager.PAGE_SIZE + 1) + "<"));
		}
		finally
		{
			deleteDevices(devices.toArray(Long[]::new));
		}
	}

	@Test
	@TestSecurity(user = "maria")
	void shouldLeaveSecondPageDeviceOutWhenFirstPageIsOpened()
	{
		// given
		String marker = "Paged" + UUID.randomUUID();
		List<Long> devices = createFreeDevices(marker, Pager.PAGE_SIZE + 1);
		try
		{
			// when
			Response response = given().queryParam("name", marker).when().get("/devices");

			// then
			response.then().body(not(containsString(marker + "-" + (Pager.PAGE_SIZE + 1) + "<")));
		}
		finally
		{
			deleteDevices(devices.toArray(Long[]::new));
		}
	}

	@Test
	@TestSecurity(user = "maria")
	void shouldShowLastPageWhenRequestedPageIsPastTheEnd()
	{
		// given
		String marker = "Paged" + UUID.randomUUID();
		List<Long> devices = createFreeDevices(marker, Pager.PAGE_SIZE + 1);
		try
		{
			// when
			Response response = given().queryParam("name", marker).queryParam("page", 99).when().get("/devices");

			// then
			response.then().body(containsString("Page 2 of 2"));
		}
		finally
		{
			deleteDevices(devices.toArray(Long[]::new));
		}
	}

	@Test
	@TestSecurity(user = "maria")
	void shouldKeepFilterInNextPageLinkWhenListIsFiltered()
	{
		// given
		String marker = "Paged" + UUID.randomUUID();
		List<Long> devices = createFreeDevices(marker, Pager.PAGE_SIZE + 1);
		try
		{
			// when
			Response response = given().queryParam("name", marker).when().get("/devices");

			// then
			response.then().body(containsString("href=\"/devices?name=" + marker + "&amp;page=2\""));
		}
		finally
		{
			deleteDevices(devices.toArray(Long[]::new));
		}
	}

	@Test
	@TestSecurity(user = "maria")
	void shouldCountAllMatchingDevicesWhenOnlyOnePageIsShown()
	{
		// given
		String marker = "Paged" + UUID.randomUUID();
		List<Long> devices = createFreeDevices(marker, Pager.PAGE_SIZE + 1);
		try
		{
			// when
			Response response = given().queryParam("name", marker).when().get("/devices");

			// then
			response.then().body(containsString((Pager.PAGE_SIZE + 1) + " devices in this list"));
		}
		finally
		{
			deleteDevices(devices.toArray(Long[]::new));
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldLeaveDeviceUnassignedWhenMemberIsDeactivated()
	{
		// given
		Long device = createFreeDevice("DeactivatedHolderLaptop");
		String username = "deactivated-" + UUID.randomUUID();
		createDeactivatedMember(username);
		try
		{
			// when
			postAssign(device, username);

			// then
			assertNull(findDevice(device).getAssignedTo());
		}
		finally
		{
			deleteDevices(device);
			deleteMember(username);
		}
	}

	@Test
	@TestSecurity(user = "maria", roles = Roles.ADMIN)
	void shouldLeaveDeactivatedMemberOutOfAssignMenu()
	{
		// given
		String marker = "MenuDevice" + UUID.randomUUID();
		Long device = createFreeDevice(marker);
		String username = "deactivated-" + UUID.randomUUID();
		createDeactivatedMember(username);
		try
		{
			// when
			Response response = given().queryParam("name", marker).when().get("/devices");

			// then
			response.then().body(not(containsString("data-assign=\"" + username + "\"")));
		}
		finally
		{
			deleteDevices(device);
			deleteMember(username);
		}
	}

	/** Devices named marker-1 to marker-count, created in that order. */
	@Transactional(TxType.REQUIRES_NEW)
	List<Long> createFreeDevices(String marker, int count)
	{
		List<Long> ids = new ArrayList<>();
		for (int number = 1; number <= count; number++)
		{
			Device device = new Device();
			device.setDeviceName(marker + "-" + number);
			deviceRepository.persist(device);
			ids.add(device.id);
		}
		return ids;
	}

	@Transactional(TxType.REQUIRES_NEW)
	void createDeactivatedMember(String username)
	{
		Member member = new Member();
		member.setFirstName("Deactivated");
		member.setLastName("Member");
		member.setUserName(username);
		member.setActive(false);
		memberRepository.persist(member);
	}

	@Transactional(TxType.REQUIRES_NEW)
	void deleteMember(String username)
	{
		memberRepository.delete("userName", username);
	}
}
