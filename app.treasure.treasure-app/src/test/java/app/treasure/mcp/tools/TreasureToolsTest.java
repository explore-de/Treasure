package app.treasure.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import app.treasure.device.domain.Device;
import app.treasure.device.domain.DeviceHistory;
import app.treasure.mcp.McpTestSupport;
import app.treasure.mcp.service.McpTokenService.IssuedToken;
import io.quarkiverse.mcp.server.test.McpAssured;
import io.quarkiverse.mcp.server.test.McpAssured.McpStreamableTestClient;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonObject;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

@QuarkusTest
class TreasureToolsTest extends McpTestSupport
{
	@TestHTTPResource
	URI testUri;

	@BeforeEach
	void pointMcpClientAtTestServer()
	{
		McpAssured.baseUri = testUri;
	}

	@Test
	void shouldRecordAssignmentUnderTokenOwnerWhenAssignDeviceIsCalled()
	{
		// given
		IssuedToken issued = adminWithToken("tools-actor");
		String holder = createTestMember(unique("tools-holder")).getUserName();
		Long deviceId = createFreeDevice(unique("ToolsLaptop"), unique("SN"));
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when
			client.when()
				.toolsCall("assign_device", Map.of("deviceId", deviceId, "username", holder), r -> {
				})
				.thenAssertResults();

			// then
			DeviceHistory entry = latestHistory(deviceId);
			assertEquals("ASSIGNED by " + issued.token().getMember().getUserName(),
				entry.getEventType() + " by " + entry.getActor().getUserName());
		}
		finally
		{
			client.disconnect();
			deleteDevice(deviceId);
			deleteToken(issued);
		}
	}

	@Test
	void shouldMakeDeviceAvailableWhenUnassignDeviceIsCalled()
	{
		// given
		IssuedToken issued = adminWithToken("tools-unassign");
		Long deviceId = createDeviceHeldBy(unique("ToolsPhone"), issued.token().getMember().getUserName());
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when
			client.when()
				.toolsCall("unassign_device", Map.of("deviceId", deviceId), r -> {
				})
				.thenAssertResults();

			// then
			assertEquals("available", findDevice(deviceId).getStatus());
		}
		finally
		{
			client.disconnect();
			deleteDevice(deviceId);
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnToolErrorWhenAssignDeviceGetsUnknownMember()
	{
		// given
		IssuedToken issued = adminWithToken("tools-unknown");
		Long deviceId = createFreeDevice(unique("ToolsTablet"), unique("SN"));
		String unknownUser = unique("nobody");
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when / then
			client.when()
				.toolsCall("assign_device", Map.of("deviceId", deviceId, "username", unknownUser),
					r -> assertEquals(
						"true: No member with username '" + unknownUser
							+ "'. Use list_members to see the usernames.",
						r.isError() + ": " + r.firstContent().asText().text()))
				.thenAssertResults();
		}
		finally
		{
			client.disconnect();
			deleteDevice(deviceId);
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnToolErrorWhenAssignDeviceGetsDeactivatedMember()
	{
		// given
		IssuedToken issued = adminWithToken("tools-deactivated");
		Long deviceId = createFreeDevice(unique("ToolsMonitor"), unique("SN"));
		String leaver = unique("leaver");
		createDeactivatedMember(leaver);
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when / then
			client.when()
				.toolsCall("assign_device", Map.of("deviceId", deviceId, "username", leaver),
					r -> assertEquals(
						"true: Test User is deactivated and cannot be given devices.",
						r.isError() + ": " + r.firstContent().asText().text()))
				.thenAssertResults();
		}
		finally
		{
			client.disconnect();
			deleteDevice(deviceId);
			deleteToken(issued);
		}
	}

	@Transactional(TxType.REQUIRES_NEW)
	void createDeactivatedMember(String username)
	{
		createTestMember(username);
		memberRepository.findByUsername(username).setActive(false);
	}

	@Test
	void shouldFindDeviceWhenSearchMatchesSerialNumber()
	{
		// given
		IssuedToken issued = adminWithToken("tools-search");
		String serial = unique("SERIAL");
		Long deviceId = createFreeDevice(unique("ToolsMonitor"), serial);
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when / then
			client.when()
				.toolsCall("list_devices", Map.of("search", serial.toLowerCase()),
					r -> assertEquals(List.of(deviceId.intValue()),
						new JsonObject(r.firstContent().asText().text()).getJsonArray("devices").stream()
							.map(d -> ((JsonObject)d).getInteger("id")).toList()))
				.thenAssertResults();
		}
		finally
		{
			client.disconnect();
			deleteDevice(deviceId);
			deleteToken(issued);
		}
	}

	@Test
	void shouldRecordCreatedHistoryUnderTokenOwnerWhenCreateDeviceIsCalled()
	{
		// given
		IssuedToken issued = adminWithToken("tools-create");
		String name = unique("ToolsNewLaptop");
		McpStreamableTestClient client = connect(issued);
		Long[] created = new Long[1];
		try
		{
			// when
			client.when()
				.toolsCall("create_device", Map.of("name", name, "group", "Laptops"),
					r -> created[0] = deviceIdOf(r.firstContent().asText().text()))
				.thenAssertResults();

			// then
			DeviceHistory entry = latestHistory(created[0]);
			assertEquals("CREATED by " + issued.token().getMember().getUserName(),
				entry.getEventType() + " by " + entry.getActor().getUserName());
		}
		finally
		{
			client.disconnect();
			if (created[0] != null)
			{
				deleteDevice(created[0]);
			}
			deleteToken(issued);
		}
	}

	@Test
	void shouldKeepFieldsLeftOutWhenUpdateDeviceChangesOnlyTheModel()
	{
		// given
		IssuedToken issued = adminWithToken("tools-update");
		String serial = unique("SN");
		Long deviceId = createFreeDevice(unique("ToolsDock"), serial);
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when
			client.when()
				.toolsCall("update_device", Map.of("deviceId", deviceId, "model", "TB4"), r -> {
				})
				.thenAssertResults();

			// then
			Device device = findDevice(deviceId);
			assertEquals("TB4 " + serial, device.getDeviceModel() + " " + device.getDeviceSerialNumber());
		}
		finally
		{
			client.disconnect();
			deleteDevice(deviceId);
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnToolErrorWhenUpdateDeviceGetsUnknownCondition()
	{
		// given
		IssuedToken issued = adminWithToken("tools-condition");
		Long deviceId = createFreeDevice(unique("ToolsMouse"), unique("SN"));
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when / then
			client.when()
				.toolsCall("update_device", Map.of("deviceId", deviceId, "condition", "like new"),
					r -> assertEquals(
						"true: Condition must be one of: perfect, lightly damaged, heavily damaged, broken.",
						r.isError() + ": " + r.firstContent().asText().text()))
				.thenAssertResults();
		}
		finally
		{
			client.disconnect();
			deleteDevice(deviceId);
			deleteToken(issued);
		}
	}

	@Test
	void shouldAddMemberWhoNeverSignedInWhenAddMemberIsCalled()
	{
		// given
		IssuedToken issued = adminWithToken("tools-add");
		String email = unique("tools-added") + "@example.com";
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when / then
			client.when()
				.toolsCall("add_member", Map.of("firstName", "Tool", "lastName", "Added", "email", email),
					r -> assertEquals(email + ": Never signed in",
						new JsonObject(r.firstContent().asText().text()).getString("username") + ": "
							+ new JsonObject(r.firstContent().asText().text()).getString("status")))
				.thenAssertResults();
		}
		finally
		{
			client.disconnect();
			deleteMemberByEmail(email);
			deleteToken(issued);
		}
	}

	@Test
	void shouldShowStatusWhenListMembersIsCalled()
	{
		// given
		IssuedToken issued = adminWithToken("tools-status");
		String username = issued.token().getMember().getUserName();
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when / then
			client.when()
				.toolsCall("list_members", Map.of(),
					r -> assertEquals(List.of("Never signed in"),
						new JsonObject(r.firstContent().asText().text()).getJsonArray("members").stream()
							.map(m -> (JsonObject)m)
							.filter(m -> username.equals(m.getString("username")))
							.map(m -> m.getString("status")).toList()))
				.thenAssertResults();
		}
		finally
		{
			client.disconnect();
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnToolErrorWhenAddMemberGetsTakenEmail()
	{
		// given
		IssuedToken issued = adminWithToken("tools-taken");
		String takenEmail = issued.token().getMember().getEmail();
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when / then
			client.when()
				.toolsCall("add_member", Map.of("firstName", "Again", "lastName", "Person", "email", takenEmail),
					r -> assertEquals("true: A member with the email " + takenEmail + " already exists.",
						r.isError() + ": " + r.firstContent().asText().text()))
				.thenAssertResults();
		}
		finally
		{
			client.disconnect();
			deleteToken(issued);
		}
	}

	@Test
	void shouldChangeOwnPhoneWhenUpdateMemberIsCalledWithoutUsername()
	{
		// given
		IssuedToken issued = adminWithToken("tools-self");
		String username = issued.token().getMember().getUserName();
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when
			client.when()
				.toolsCall("update_member", Map.of("phone", "+49 89 777"), r -> {
				})
				.thenAssertResults();

			// then
			assertEquals("+49 89 777", phoneOf(username));
		}
		finally
		{
			client.disconnect();
			deleteToken(issued);
		}
	}

	@Test
	void shouldStoreGivenPickupTimeWhenAssignDeviceGetsOne()
	{
		// given
		IssuedToken issued = adminWithToken("tools-pickup-assign");
		String holder = createTestMember(unique("tools-pickup-holder")).getUserName();
		Long deviceId = createFreeDevice(unique("ToolsPickup"), unique("SN"));
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when
			client.when()
				.toolsCall("assign_device", Map.of("deviceId", deviceId, "username", holder, "pickupTime", "2026-03-15T09:30"), r -> {
				})
				.thenAssertResults();

			// then
			assertEquals(LocalDateTime.of(2026, 3, 15, 9, 30), findDevice(deviceId).getPickupTime());
		}
		finally
		{
			client.disconnect();
			deleteDevice(deviceId);
			deleteToken(issued);
		}
	}

	@Test
	void shouldCorrectPickupTimeWhenAssignDeviceNamesTheCurrentHolder()
	{
		// given
		IssuedToken issued = adminWithToken("tools-pickup-again");
		String holder = issued.token().getMember().getUserName();
		Long deviceId = createDeviceHeldBy(unique("ToolsPickupAgain"), holder);
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when
			client.when()
				.toolsCall("assign_device", Map.of("deviceId", deviceId, "username", holder, "pickupTime", "2026-03-15T09:30"), r -> {
				})
				.thenAssertResults();

			// then
			assertEquals(LocalDateTime.of(2026, 3, 15, 9, 30), findDevice(deviceId).getPickupTime());
		}
		finally
		{
			client.disconnect();
			deleteDevice(deviceId);
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnToolErrorWhenAssignDeviceGetsFuturePickupTime()
	{
		// given
		IssuedToken issued = adminWithToken("tools-pickup-future");
		String holder = createTestMember(unique("tools-future-holder")).getUserName();
		Long deviceId = createFreeDevice(unique("ToolsFuture"), unique("SN"));
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when / then
			client.when()
				.toolsCall("assign_device", Map.of("deviceId", deviceId, "username", holder, "pickupTime", "2999-01-01T00:00"),
					r -> assertEquals("true: Pickup time cannot be in the future.",
						r.isError() + ": " + r.firstContent().asText().text()))
				.thenAssertResults();
		}
		finally
		{
			client.disconnect();
			deleteDevice(deviceId);
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnToolErrorWhenAssignDeviceGetsUnreadablePickupTime()
	{
		// given
		IssuedToken issued = adminWithToken("tools-pickup-format");
		String holder = createTestMember(unique("tools-format-holder")).getUserName();
		Long deviceId = createFreeDevice(unique("ToolsFormat"), unique("SN"));
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when / then
			client.when()
				.toolsCall("assign_device", Map.of("deviceId", deviceId, "username", holder, "pickupTime", "15.03.2026"),
					r -> assertEquals("true: Pickup time must be written as yyyy-MM-ddTHH:mm, e.g. 2026-03-15T09:30.",
						r.isError() + ": " + r.firstContent().asText().text()))
				.thenAssertResults();
		}
		finally
		{
			client.disconnect();
			deleteDevice(deviceId);
			deleteToken(issued);
		}
	}

	@Test
	void shouldCorrectPickupTimeWhenUpdateDeviceGetsOne()
	{
		// given
		IssuedToken issued = adminWithToken("tools-pickup-update");
		Long deviceId = createDeviceHeldBy(unique("ToolsPickupUpdate"), issued.token().getMember().getUserName());
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when
			client.when()
				.toolsCall("update_device", Map.of("deviceId", deviceId, "pickupTime", "2026-03-15T09:30"), r -> {
				})
				.thenAssertResults();

			// then
			assertEquals(LocalDateTime.of(2026, 3, 15, 9, 30), findDevice(deviceId).getPickupTime());
		}
		finally
		{
			client.disconnect();
			deleteDevice(deviceId);
			deleteToken(issued);
		}
	}

	@Test
	void shouldRecordPickupTimeChangeUnderTokenOwnerWhenUpdateDeviceGetsOne()
	{
		// given
		IssuedToken issued = adminWithToken("tools-pickup-history");
		Long deviceId = createDeviceHeldBy(unique("ToolsPickupHistory"), issued.token().getMember().getUserName());
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when
			client.when()
				.toolsCall("update_device", Map.of("deviceId", deviceId, "pickupTime", "2026-03-15T09:30"), r -> {
				})
				.thenAssertResults();

			// then
			DeviceHistory entry = latestHistory(deviceId);
			assertEquals("pickupTime 2026-03-15T09:30 by " + issued.token().getMember().getUserName(),
				entry.getFieldName() + " " + entry.getNewValue() + " by " + entry.getActor().getUserName());
		}
		finally
		{
			client.disconnect();
			deleteDevice(deviceId);
			deleteToken(issued);
		}
	}

	@Test
	void shouldReturnToolErrorWhenUpdateDeviceGetsPickupTimeForAvailableDevice()
	{
		// given
		IssuedToken issued = adminWithToken("tools-pickup-free");
		Long deviceId = createFreeDevice(unique("ToolsPickupFree"), unique("SN"));
		McpStreamableTestClient client = connect(issued);
		try
		{
			// when / then
			client.when()
				.toolsCall("update_device", Map.of("deviceId", deviceId, "pickupTime", "2026-03-15T09:30"),
					r -> assertEquals("true: Only an assigned device has a pickup time.",
						r.isError() + ": " + r.firstContent().asText().text()))
				.thenAssertResults();
		}
		finally
		{
			client.disconnect();
			deleteDevice(deviceId);
			deleteToken(issued);
		}
	}

	@Transactional(TxType.REQUIRES_NEW)
	String phoneOf(String username)
	{
		return memberRepository.findByUsername(username).getPhone();
	}

	@Transactional(TxType.REQUIRES_NEW)
	void deleteMemberByEmail(String email)
	{
		memberRepository.delete("lower(email) = ?1", email.toLowerCase());
	}

	private static Long deviceIdOf(String deviceDetailsJson)
	{
		return new JsonObject(deviceDetailsJson).getJsonObject("summary").getLong("id");
	}

	private static McpStreamableTestClient connect(IssuedToken issued)
	{
		return McpAssured.newStreamableClient().setBearerToken(issued.secret()).build().connect();
	}

	@Transactional(TxType.REQUIRES_NEW)
	Long createDeviceHeldBy(String name, String username)
	{
		Device device = new Device();
		device.setDeviceName(name);
		device.setPickupTime(LocalDateTime.now());
		device.setAssignedTo(memberRepository.findByUsername(username));
		deviceRepository.persist(device);
		return device.id;
	}

	@Transactional(TxType.REQUIRES_NEW)
	DeviceHistory latestHistory(Long deviceId)
	{
		DeviceHistory entry = deviceHistoryRepository.forDevice(deviceId).get(0);
		entry.getActor().getUserName();
		return entry;
	}
}
