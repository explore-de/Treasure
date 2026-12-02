package app.treasure.member.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.microprofile.jwt.JsonWebToken;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import app.treasure.member.domain.Member;
import app.treasure.member.repository.MemberRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

/**
 * Creates the Member row for a person the first time they sign in through the
 * identity provider. Dev mode bootstraps its demo users; on a stand members
 * come into existence here or when an admin adds them; this class links such a
 * member to their login on the first sign-in.
 * <p>
 * It also keeps what a sign-in says about a member: when it happened and
 * whether it carried the admin role. API keys are measured against both.
 */
@ApplicationScoped
public class MemberProvisioningService
{
	private static final Logger LOG = LoggerFactory.getLogger(MemberProvisioningService.class);
	static final String INVITE_TYPE_SSO = "SSO";

	@Inject
	MemberRepository memberRepository;

	/**
	 * Usernames already confirmed to have a Member row, to skip the lookup on
	 * later requests.
	 */
	private final Set<String> knownUsernames = ConcurrentHashMap.newKeySet();

	/**
	 * A member's sign-in is written at most this often, not on every request of
	 * a session: the time is compared against a limit counted in days.
	 */
	static final Duration SIGN_IN_RESOLUTION = Duration.ofHours(1);

	/** What was last written for a username, to skip the write until then. */
	private record RecordedSignIn(Instant at, boolean admin)
	{
	}

	private final Map<String, RecordedSignIn> recordedSignIns = new ConcurrentHashMap<>();

	public boolean isKnown(String username)
	{
		return knownUsernames.contains(username);
	}

	/**
	 * Whether a sign-in of this user with this role was written recently, so
	 * the request has nothing to record. A changed role always has.
	 */
	public boolean isSignInRecorded(String username, boolean admin)
	{
		RecordedSignIn recorded = recordedSignIns.get(username);
		return recorded != null && recorded.admin() == admin
			&& recorded.at().isAfter(Instant.now().minus(SIGN_IN_RESOLUTION));
	}

	/**
	 * Stores that the member is using the web app with a login right now, and
	 * whether that login carries the admin role.
	 */
	@Transactional(TxType.REQUIRES_NEW)
	public void recordSignIn(String username, boolean admin)
	{
		Member member = memberRepository.findByUsername(username);
		if (member == null)
		{
			return;
		}
		Instant now = Instant.now();
		member.setLastSignInAt(now);
		if (member.isAdmin() != admin)
		{
			LOG.info("Member {} ({}) {} the admin role with this sign-in", member.getDisplayName(), username,
				admin ? "gained" : "lost");
			member.setAdmin(admin);
		}
		recordedSignIns.put(username, new RecordedSignIn(now, admin));
	}

	/**
	 * Makes sure a Member exists for the signed-in user, creating it from the
	 * token claims if needed.
	 *
	 * @param username
	 *            The principal name, which is the username the app uses
	 *            everywhere
	 * @param token
	 *            The ID token with the user's profile claims
	 * @return the member
	 */
	@Transactional(TxType.REQUIRES_NEW)
	public Member ensureMember(String username, JsonWebToken token)
	{
		Member member = memberRepository.findByUsername(username);
		if (member == null)
		{
			member = findNeverSignedInByEmail(username, token);
		}
		if (member == null)
		{
			member = createFromToken(username, token);
			LOG.info("Created member {} ({}) on first login", member.getDisplayName(), username);
		}
		else if (member.isNeverSignedIn())
		{
			// the login may spell the name differently than the admin typed it
			member.setUserName(username);
			member.setSubject(firstClaim(token, "oid", "sub"));
			member.setJoinedAt(Instant.now());
			memberRepository.flush();
			LOG.info("Member {} ({}) signed in for the first time", member.getDisplayName(), username);
		}
		knownUsernames.add(username);
		return member;
	}

	/**
	 * The member who never signed in and whose email matches the login, or
	 * null.
	 */
	private Member findNeverSignedInByEmail(String username, JsonWebToken token)
	{
		String email = loginEmail(username, token);
		if (email == null)
		{
			return null;
		}
		Member existing = memberRepository.findByEmail(email);
		return existing != null && existing.isNeverSignedIn() ? existing : null;
	}

	private static String loginEmail(String username, JsonWebToken token)
	{
		String email = firstClaim(token, "email", "upn");
		return email == null && username.contains("@") ? username : email;
	}

	private Member createFromToken(String username, JsonWebToken token)
	{
		String email = loginEmail(username, token);
		String firstName = firstClaim(token, "given_name");
		String lastName = firstClaim(token, "family_name");
		if (firstName == null || lastName == null)
		{
			String[] parts = splitName(firstClaim(token, "name"), username);
			firstName = firstName != null ? firstName : parts[0];
			lastName = lastName != null ? lastName : parts[1];
		}

		Member member = new Member();
		member.setUserName(username);
		member.setEmail(email);
		member.setFirstName(firstName);
		member.setLastName(lastName);
		member.setSubject(firstClaim(token, "oid", "sub"));
		member.setInviteType(INVITE_TYPE_SSO);
		member.setJoinedAt(Instant.now());
		// written right away, so a second request of the same first sign-in
		// fails here, where FirstLoginFilter can retry, and not at commit
		memberRepository.persistAndFlush(member);
		return member;
	}

	private static String firstClaim(JsonWebToken token, String... names)
	{
		for (String name : names)
		{
			Object value = token.getClaim(name);
			if (value instanceof String text && !text.isBlank())
			{
				return text.trim();
			}
		}
		return null;
	}

	/**
	 * Derives first and last name when the token has no name claims: from the
	 * display name ("Maria Schmidt"), else from the username
	 * ("maria.schmidt@example.com"). Both parts are always filled, because a
	 * Member must have a first and a last name.
	 */
	private static String[] splitName(String displayName, String username)
	{
		String[] words = displayName == null || displayName.isBlank() ? new String[0] : displayName.trim().split("\\s+");
		if (words.length >= 2)
		{
			return new String[] { words[0], String.join(" ", Arrays.copyOfRange(words, 1, words.length)) };
		}
		String localPart = username.contains("@") ? username.substring(0, username.indexOf('@')) : username;
		List<String> parts = Arrays.stream(localPart.split("[._-]+")).filter(p -> !p.isBlank()).toList();
		String first = words.length == 1 ? words[0] : capitalize(parts.isEmpty() ? username : parts.get(0));
		String last = parts.size() >= 2 ? capitalize(parts.get(parts.size() - 1)) : first;
		return new String[] { first, last };
	}

	/** "mustermann" becomes "Mustermann". */
	private static String capitalize(String word)
	{
		return word.isEmpty() ? word : Character.toUpperCase(word.charAt(0)) + word.substring(1);
	}
}
