package app.treasure.mcp.api;

import java.util.List;

import org.jboss.resteasy.reactive.ResponseHeader;
import org.jboss.resteasy.reactive.RestForm;

import app.treasure.mcp.domain.McpToken;
import app.treasure.mcp.repository.McpTokenRepository;
import app.treasure.mcp.service.McpTokenService;
import app.treasure.member.domain.Member;
import app.treasure.member.repository.MemberRepository;
import app.treasure.shared.security.Roles;
import app.treasure.shared.util.FlashKeys;
import io.quarkiverse.renarde.Controller;
import io.quarkus.qute.CheckedTemplate;
import io.quarkus.qute.TemplateInstance;
import jakarta.annotation.security.RolesAllowed;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.UriInfo;

/**
 * Personal API tokens for the MCP endpoint, for admins only. Each admin manages
 * only their own tokens; a new token is shown once, on the page the create form
 * returns. A token may be given an expiry of a number of days when it is
 * created.
 */
@RolesAllowed(Roles.ADMIN)
@Path("/tokens")
public class TokenResource extends Controller
{
	private static final int MAX_NAME_LENGTH = 100;

	/** The longest expiry a token can be created with, about ten years. */
	static final int MAX_EXPIRY_DAYS = 3650;

	/** Marks an expiry form value that is neither blank nor a usable number. */
	private static final int BAD_EXPIRY = -1;

	@Inject
	McpTokenRepository tokenRepository;

	@Inject
	McpTokenService tokenService;

	@Inject
	MemberRepository memberRepository;

	@Inject
	SecurityIdentity securityIdentity;

	@CheckedTemplate
	public static class Templates
	{
		private Templates()
		{
			// static
		}

		public static native TemplateInstance index(List<McpToken> tokens, String newSecret, String mcpUrl,
			long signInMaxAgeDays);
	}

	@GET
	@Path("")
	public TemplateInstance index(@Context UriInfo uriInfo)
	{
		return Templates.index(myTokens(), null, mcpUrl(uriInfo), tokenService.getSignInMaxAgeDays());
	}

	@POST
	@Path("")
	@Transactional
	// the page shows the new key: no browser or proxy may keep a copy
	@ResponseHeader(name = "Cache-Control", value = "no-store")
	public TemplateInstance create(@RestForm String name, @RestForm String expiresInDays, @Context UriInfo uriInfo)
	{
		Member member = currentMember();
		if (member == null)
		{
			flash(FlashKeys.ERROR, i18n.getMessage("token.flash.noProfile"));
			seeOther("/tokens");
			return null;
		}
		if (name == null || name.isBlank() || name.trim().length() > MAX_NAME_LENGTH)
		{
			flash(FlashKeys.ERROR, i18n.formatMessage("token.flash.badName", MAX_NAME_LENGTH));
			seeOther("/tokens");
			return null;
		}
		int days = expiryDays(expiresInDays);
		if (days == BAD_EXPIRY)
		{
			flash(FlashKeys.ERROR, i18n.formatMessage("token.flash.badExpiry", MAX_EXPIRY_DAYS));
			seeOther("/tokens");
			return null;
		}
		McpTokenService.IssuedToken issued = tokenService.issue(member, name, days == 0 ? null : days);
		// rendered directly instead of redirecting, so the secret never travels
		// in a flash cookie
		return Templates.index(myTokens(), issued.secret(), mcpUrl(uriInfo), tokenService.getSignInMaxAgeDays());
	}

	@POST
	@Path("/{id}/revoke")
	@Transactional
	public void revoke(@PathParam("id") Long id)
	{
		if (tokenService.revoke(id, currentMember()))
		{
			flash(FlashKeys.SUCCESS, i18n.getMessage("token.flash.revoked"));
		}
		else
		{
			flash(FlashKeys.ERROR, i18n.getMessage("token.flash.gone"));
		}
		seeOther("/tokens");
	}

	/**
	 * The expiry the form asked for in days: 0 for a blank value, which is a
	 * key that never expires, and {@link #BAD_EXPIRY} for anything that is not
	 * a whole number from 1 to {@link #MAX_EXPIRY_DAYS}.
	 */
	private static int expiryDays(String formValue)
	{
		if (formValue == null || formValue.isBlank())
		{
			return 0;
		}
		try
		{
			int days = Integer.parseInt(formValue.trim());
			return days >= 1 && days <= MAX_EXPIRY_DAYS ? days : BAD_EXPIRY;
		}
		catch (NumberFormatException e)
		{
			return BAD_EXPIRY;
		}
	}

	private List<McpToken> myTokens()
	{
		Member member = currentMember();
		return member != null ? tokenRepository.findByMember(member) : List.of();
	}

	private Member currentMember()
	{
		return memberRepository.findByUsername(securityIdentity.getPrincipal().getName());
	}

	private static String mcpUrl(UriInfo uriInfo)
	{
		return uriInfo.getBaseUriBuilder().replacePath("/mcp").build().toString();
	}
}
