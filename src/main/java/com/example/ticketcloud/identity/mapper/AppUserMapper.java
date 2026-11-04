package com.example.ticketcloud.identity.mapper;

import com.example.ticketcloud.identity.model.AppUser;
import org.apache.ibatis.annotations.*;

@Mapper
public interface AppUserMapper {

    @Insert("insert into app_user (username , password_hash , role , enabled) values (#{username} ,#{passwordHash},#{role},#{enabled})")
    @Options(useGeneratedKeys = true , keyProperty = "id")
    int insert( AppUser user);

    @Select("select id , username ,password_hash as passwordHash , role , enabled , created_at as createdAt from app_user where username = #{username}" )
    AppUser findByUsername(@Param("username") String username);
}
