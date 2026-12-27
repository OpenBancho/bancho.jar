package com.osuserverlist.bjar.handlers.api.groups;

import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.models.database.GroupEntity;
import com.osuserverlist.bjar.modules.main.WebEngine;
import com.osuserverlist.bjar.modules.main.WebEngine.Host;
import com.osuserverlist.bjar.modules.main.WebEngine.Path;
import com.osuserverlist.bjar.repos.GroupRepository;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiResponse;

/** One group and who is in it. */
@Host({"api.", "server", ""})
@Path("/api/v1/get_group")
@WebEngine.HttpMethod("GET")
public final class GroupAPIHandler implements Handler {

    @Override
    @OpenApi(
        summary = "Group details",
        description = "A group and its members by name. The pp are those of osu! without relax.",
        tags = { "Groups" },
        queryParams = {
            @OpenApiParam(name = "id", type = Integer.class, required = true, description = "Group id.")
        },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.GroupResponse.class) },
                description = "The group"
            ),
            @OpenApiResponse(
                status = "404",
                content = { @OpenApiContent(from = ApiDto.ErrorResponse.class) },
                description = "No such group"
            )
        },
        path = "/api/v1/get_group",
        methods = HttpMethod.GET
    )
    public void handle(@NotNull Context ctx) {
        GroupEntity group = GroupRepository.findById(ApiPagination.intParam(ctx, "id", 0));
        if (group == null) {
            ApiAuth.notFound(ctx, "There is no such group.");
            return;
        }

        Map<String, Object> map = GroupRepository.publicGroup(group);
        map.put("description", group.getDescription());

        Map<String, Object> body = ApiAuth.success();
        body.put("group", map);
        body.put("members", GroupRepository.publicMembers(group.getId()));
        ctx.json(body);
    }
}
