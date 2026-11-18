package com.example.ticketcloud.identity.mapper;

import com.example.ticketcloud.identity.model.AppUser;
import org.apache.ibatis.annotations.*;

/** 读写用户账号表。 */
@Mapper
public interface AppUserMapper {

    /** 新增一条用户账号记录并返回受影响行数。 */
    @Insert("insert into app_user (username , password_hash , role , enabled) values (#{username} ,#{passwordHash},#{role},#{enabled})")
    @Options(useGeneratedKeys = true , keyProperty = "id")
    int insert( AppUser user);

    /** 按用户名读取用户账号。 */
    @Select("select id , username ,password_hash as passwordHash , role , enabled , created_at as createdAt from app_user where username = #{username}" )
    AppUser findByUsername(@Param("username") String username);
}
