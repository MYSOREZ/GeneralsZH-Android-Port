/*
**	Command & Conquer Generals Zero Hour(tm)
**	Copyright 2025 Electronic Arts Inc.
**
**	This program is free software: you can redistribute it and/or modify
**	it under the terms of the GNU General Public License as published by
**	the Free Software Foundation, either version 3 of the License, or
**	(at your option) any later version.
**
**	This program is distributed in the hope that it will be useful,
**	but WITHOUT ANY WARRANTY; without even the implied warranty of
**	MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
**	GNU General Public License for more details.
**
**	You should have received a copy of the GNU General Public License
**	along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/

// GeneralsX @feature Android port 13/11/2026 Cheats for games against the computer only (campaign,
// skirmish, Generals' Challenge), asked for by a player. The menu (CheatMenu.cpp) sends
// MSG_GX_SINGLE_PLAYER_CHEAT, and the game logic applies it (GameLogicDispatch.cpp): so the cheat is
// part of the game's record and a replay of the game repeats it. The logic refuses it whenever the
// game has more than one human player, live or in a replay, so a network game can never take one.
#pragma once

#include "Common/Player.h"
#include "Common/PlayerList.h"
#include "GameNetwork/GameInfo.h"
#include "GameLogic/GameLogic.h"

namespace GXSinglePlayerCheat
{
enum Cheat
{
	ADD_CASH = 0,          ///< +10000 money
	TOGGLE_INSTANT_BUILD,  ///< every unit, building and upgrade done at once (Player::buildsInstantly)
	REVEAL_MAP,            ///< the whole map revealed
	ADD_GENERAL_POINT,     ///< one General's point (science purchase point)
	COUNT
};

/// Humans in the game's own slots (TheGameInfo: skirmish, General's Challenge, network game, or the
/// slots a replay recorded). A campaign mission has no slots, so it counts none.
/// GeneralsX @bugfix Android port 09/12/2026 This used to count the map's sides flagged human, but
/// campaign maps flag scripted sides human too (MD_CHI01: CINE_IntroChina, CINE_IntroGla,
/// PlyrAmerica; MD_USA04: five), so the cheats worked only in the few missions with one such side
/// (issue #104: USA mission 1 yes, the next missions no).
inline Int humanSlots()
{
	Int humans = 0;
	if (TheGameInfo)
		for (Int i = 0; i < MAX_SLOTS; ++i)
		{
			const GameSlot *slot = TheGameInfo->getConstSlot(i);
			if (slot && slot->isHuman())
				++humans;
		}
	return humans;
}

/// Logic side, the same on every machine and in a replay: never in a LAN or online game, and never
/// replaying one (a replay's mode is GAME_REPLAY, so its recorded slots decide).
inline Bool allowedInLogic()
{
	return TheGameLogic && !TheGameLogic->isInMultiplayerGame() && humanSlots() <= 1;
}

inline Bool menuAvailable()
{
	return TheGameLogic && TheGameLogic->isInGame() && !TheGameLogic->isInShellGame()
		&& !TheGameLogic->isInReplayGame() && allowedInLogic();
}
}
