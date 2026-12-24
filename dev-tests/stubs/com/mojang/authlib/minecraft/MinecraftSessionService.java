package com.mojang.authlib.minecraft;

import java.util.UUID;
import com.mojang.authlib.exceptions.AuthenticationException;
public interface MinecraftSessionService { void joinServer(UUID id,String token,String serverId) throws AuthenticationException; }
