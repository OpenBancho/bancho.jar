package com.osuserverlist.bjar.handlers.api.groups;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.NotNull;

import com.osuserverlist.bjar.handlers.api.oauth.ApiAuth;
import com.osuserverlist.bjar.models.api.ApiDto;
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
import io.javalin.openapi.OpenApiResponse;

/** The groups of the server for everybody. The staff panel has its own list, which also counts restricted members. */
@Host({"api.", "server", ""})
@Path("/api/v1/get_groups")
@WebEngine.HttpMethod("GET")
public final class GroupsAPIHandler implements Handler {

    @Override
    @OpenApi(
        summary = "Groups",
        description = "Every group with the number of its members.",
        tags = { "Groups" },
        responses = {
            @OpenApiResponse(
                status = "200",
                content = { @OpenApiContent(from = ApiDto.GroupsResponse.class) },
                description = "The groups, by name"
            )
        },
        path = "/api/v1/get_groups",
        methods = HttpMethod.GET
    )
    public void handle(@NotNull Context ctx) {
        Map<Integer, Integer> members = GroupRepository.countPublicMembers();
        List<Map<String, Object>> groups = new ArrayList<>();

        for (GroupEntity group : GroupRepository.findAll()) {
            Map<String, Object> map = GroupRepository.publicGroup(group);
            map.put("description", group.getDescription());
            map.put("members", members.getOrDefault(group.getId(), 0));
            groups.add(map);
        }

        Map<String, Object> body = ApiAuth.success();
        body.put("groups", groups);
        ctx.json(body);
    }
}
