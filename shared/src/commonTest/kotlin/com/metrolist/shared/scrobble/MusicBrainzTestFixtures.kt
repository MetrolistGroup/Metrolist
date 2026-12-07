/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.scrobble

/** Verbatim MusicBrainz /ws/2/recording/ JSON responses recorded for parser and fallback tests. */
internal object MusicBrainzTestFixtures {
    val EMPTY_RECORDINGS: String =
        "{\"created\":\"2026-12-07T09:40:01.136Z\",\"count\":0,\"offset\":0,\"recordings\":[]}"

    val JACKIE_CHAN_SPLIT: String =
        "{\"created\":\"2026-12-07T09:40:21.048Z\",\"count\":7,\"offset\":0,\"recordings\":[{\"id\":\"706" +
            "4b39d-0532-4c0f-8953-f016d2ab80e1\",\"score\":100,\"artist-credit-id\":\"746c5c9c-55a4-3f9a-8058" +
            "-1e15298c7822\",\"title\":\"Jackie Chan\",\"length\":217000,\"video\":null,\"artist-credit\":[{" +
            "\"joinphrase\":\" & \",\"name\":\"Tiësto\",\"artist\":{\"id\":\"aabb1d9f-be12-45b3-a84d-a1fc3e81" +
            "81fd\",\"name\":\"Tiësto\",\"sort-name\":\"Tiësto\",\"disambiguation\":\"Dutch DJ and record pro" +
            "ducer\",\"aliases\":[{\"sort-name\":\"DJ Tiesta\",\"type-id\":\"1937e404-b981-3cb7-8151-4c86ebfc" +
            "8d8e\",\"name\":\"DJ Tiesta\",\"locale\":null,\"type\":\"Search hint\",\"primary\":null,\"begin-" +
            "date\":null,\"end-date\":null},{\"sort-name\":\"ティエスト\",\"type-id\":\"894afba6-2816-3c24-8072-ea" +
            "db66bd04bc\",\"name\":\"ティエスト\",\"locale\":\"ja\",\"type\":\"Artist name\",\"primary\":null,\"be" +
            "gin-date\":null,\"end-date\":null},{\"sort-name\":\"Ti-Sto\",\"name\":\"Ti-Sto\",\"locale\":null" +
            ",\"type\":null,\"primary\":null,\"begin-date\":null,\"end-date\":null},{\"sort-name\":\"Triësto" +
            "\",\"type-id\":\"1937e404-b981-3cb7-8151-4c86ebfc8d8e\",\"name\":\"Triësto\",\"locale\":null,\"t" +
            "ype\":\"Search hint\",\"primary\":null,\"begin-date\":null,\"end-date\":null},{\"sort-name\":\"T" +
            "iësto & Maxi Jazz\",\"type-id\":\"1937e404-b981-3cb7-8151-4c86ebfc8d8e\",\"name\":\"Tiësto & Max" +
            "i Jazz\",\"locale\":null,\"type\":\"Search hint\",\"primary\":null,\"begin-date\":null,\"end-dat" +
            "e\":null},{\"sort-name\":\"Maxi Jazz & Tiësto\",\"type-id\":\"1937e404-b981-3cb7-8151-4c86ebfc8d" +
            "8e\",\"name\":\"Maxi Jazz & Tiësto\",\"locale\":null,\"type\":\"Search hint\",\"primary\":null," +
            "\"begin-date\":null,\"end-date\":null},{\"sort-name\":\"DJ Tïesto\",\"type-id\":\"1937e404-b981-" +
            "3cb7-8151-4c86ebfc8d8e\",\"name\":\"DJ Tïesto\",\"locale\":null,\"type\":\"Search hint\",\"prima" +
            "ry\":null,\"begin-date\":null,\"end-date\":null},{\"sort-name\":\"DJ Tiësto\",\"type-id\":\"894a" +
            "fba6-2816-3c24-8072-eadb66bd04bc\",\"name\":\"DJ Tiësto\",\"locale\":null,\"type\":\"Artist name" +
            "\",\"primary\":null,\"begin-date\":null,\"end-date\":null},{\"sort-name\":\"Tiesto\",\"type-id\"" +
            ":\"1937e404-b981-3cb7-8151-4c86ebfc8d8e\",\"name\":\"Tiesto\",\"locale\":null,\"type\":\"Search " +
            "hint\",\"primary\":null,\"begin-date\":null,\"end-date\":null},{\"sort-name\":\"DJ Testo\",\"typ" +
            "e-id\":\"1937e404-b981-3cb7-8151-4c86ebfc8d8e\",\"name\":\"DJ Testo\",\"locale\":null,\"type\":" +
            "\"Search hint\",\"primary\":null,\"begin-date\":null,\"end-date\":null},{\"sort-name\":\"DJ Ties" +
            "to\",\"type-id\":\"1937e404-b981-3cb7-8151-4c86ebfc8d8e\",\"name\":\"DJ Tiesto\",\"locale\":null" +
            ",\"type\":\"Search hint\",\"primary\":null,\"begin-date\":null,\"end-date\":null}]}},{\"joinphra" +
            "se\":\" ft. \",\"name\":\"Dzeko\",\"artist\":{\"id\":\"7eb0fbce-7e15-4620-a11f-e4d9a310d1e3\",\"" +
            "name\":\"Dzeko\",\"sort-name\":\"Dzeko\",\"disambiguation\":\"dance, club, electro\"}},{\"joinph" +
            "rase\":\" & \",\"name\":\"Preme\",\"artist\":{\"id\":\"39792e67-a336-4842-9ed6-39854c6c8ff0\",\"" +
            "name\":\"Preme\",\"sort-name\":\"Preme\",\"disambiguation\":\"formerly P. Reign\",\"aliases\":[{" +
            "\"sort-name\":\"Preme\",\"type-id\":\"894afba6-2816-3c24-8072-eadb66bd04bc\",\"name\":\"Preme\"," +
            "\"locale\":null,\"type\":\"Artist name\",\"primary\":null,\"begin-date\":null,\"end-date\":null}" +
            ",{\"sort-name\":\"Humphrey, Raynford\",\"type-id\":\"d4dcd0c0-b341-3612-a332-c0ce797b25cf\",\"na" +
            "me\":\"Raynford Humphrey\",\"locale\":null,\"type\":\"Legal name\",\"primary\":null,\"begin-date" +
            "\":null,\"end-date\":null}]}},{\"name\":\"Post Malone\",\"artist\":{\"id\":\"b1e26560-60e5-4236-" +
            "bbdb-9aa5a8d5ee19\",\"name\":\"Post Malone\",\"sort-name\":\"Post Malone\",\"aliases\":[{\"sort-" +
            "name\":\"포스트 말론\",\"type-id\":\"894afba6-2816-3c24-8072-eadb66bd04bc\",\"name\":\"포스트 말론\",\"loc" +
            "ale\":\"ko\",\"type\":\"Artist name\",\"primary\":true,\"begin-date\":null,\"end-date\":null},{" +
            "\"sort-name\":\"Post, Austin\",\"name\":\"Austin Post\",\"locale\":null,\"type\":null,\"primary" +
            "\":null,\"begin-date\":null,\"end-date\":null},{\"sort-name\":\"Post, Austin Richard\",\"type-id" +
            "\":\"894afba6-2816-3c24-8072-eadb66bd04bc\",\"name\":\"Austin Richard Post\",\"locale\":null,\"t" +
            "ype\":\"Artist name\",\"primary\":null,\"begin-date\":null,\"end-date\":null},{\"sort-name\":\"P" +
            "ost, Austin Richard\",\"type-id\":\"d4dcd0c0-b341-3612-a332-c0ce797b25cf\",\"name\":\"Austin Ric" +
            "hard Post\",\"locale\":null,\"type\":\"Legal name\",\"primary\":null,\"begin-date\":null,\"end-d" +
            "ate\":null}]}}],\"first-release-date\":\"2018\",\"releases\":[{\"id\":\"c7365baf-7b93-40f3-b617-" +
            "e254582bf90b\",\"status-id\":\"4e304316-386d-3409-af2e-78857eec5cfe\",\"artist-credit-id\":\"949" +
            "a7fd5-fe73-3e8f-922e-01ff4ca958f7\",\"count\":5,\"title\":\"Slam! Dance 1000\",\"status\":\"Offi" +
            "cial\",\"artist-credit\":[{\"name\":\"Various Artists\",\"artist\":{\"id\":\"89ad4ac3-39f7-470e-" +
            "963a-56509c546377\",\"name\":\"Various Artists\",\"sort-name\":\"Various Artists\",\"disambiguat" +
            "ion\":\"add compilations to this artist\"}}],\"release-group\":{\"id\":\"65d8841d-207a-4868-82a0" +
            "-aaa0757ad171\",\"type-id\":\"dd2a21e1-0c00-3729-a7a0-de60b84eb5d1\",\"primary-type-id\":\"f529b" +
            "476-6e62-324f-b0aa-1f3e33d313fc\",\"title\":\"Slam! Dance 1000\",\"primary-type\":\"Album\",\"se" +
            "condary-types\":[\"Compilation\"],\"secondary-type-ids\":[\"dd2a21e1-0c00-3729-a7a0-de60b84eb5d1" +
            "\"]},\"date\":\"2018\",\"country\":\"NL\",\"release-events\":[{\"date\":\"2018\",\"area\":{\"id" +
            "\":\"ef1b7cc0-cd26-36f4-8ea0-04d9623786c7\",\"name\":\"Netherlands\",\"sort-name\":\"Netherlands" +
            "\",\"iso-3166-1-codes\":[\"NL\"]}}],\"track-count\":111,\"media\":[{\"id\":\"7e6937d2-5c43-39ef-" +
            "8b8e-49fca4c866d2\",\"position\":4,\"format\":\"CD\",\"track\":[{\"id\":\"a800bef3-9fb2-46da-a1c" +
            "3-438a6c729847\",\"number\":\"4\",\"title\":\"Jackie Chan\",\"length\":217000}],\"track-count\":" +
            "22,\"track-offset\":3}]}]}]}"

    val NEKOZILLA_FREE: String =
        "{\"created\":\"2026-12-07T09:40:45.487Z\",\"count\":3161816,\"offset\":0,\"recordings\":[{\"id\"" +
            ":\"86fcdf01-379a-4fb3-9841-75bf54698bca\",\"score\":100,\"artist-credit-id\":\"f48e7cdc-bf9a-38d" +
            "d-b8f0-f6e887c37bd9\",\"title\":\"Nekozilla (LFZ remix)\",\"length\":184000,\"video\":null,\"art" +
            "ist-credit\":[{\"name\":\"Different Heaven\",\"artist\":{\"id\":\"0a2137e1-6172-407d-b580-43d426" +
            "a50ac5\",\"name\":\"Different Heaven\",\"sort-name\":\"Different Heaven\",\"aliases\":[{\"sort-n" +
            "ame\":\"Perea Córdoba, Álvaro\",\"type-id\":\"d4dcd0c0-b341-3612-a332-c0ce797b25cf\",\"name\":\"" +
            "Álvaro Perea Córdoba\",\"locale\":null,\"type\":\"Legal name\",\"primary\":null,\"begin-date\":n" +
            "ull,\"end-date\":null}]}}],\"first-release-date\":\"2016-11-20\",\"releases\":[{\"id\":\"49cdbba" +
            "7-8f4f-472c-bfda-f7437ceee555\",\"status-id\":\"4e304316-386d-3409-af2e-78857eec5cfe\",\"artist-" +
            "credit-id\":\"f48e7cdc-bf9a-38dd-b8f0-f6e887c37bd9\",\"count\":1,\"title\":\"Nekozilla (LFZ remi" +
            "x)\",\"status\":\"Official\",\"artist-credit\":[{\"name\":\"Different Heaven\",\"artist\":{\"id" +
            "\":\"0a2137e1-6172-407d-b580-43d426a50ac5\",\"name\":\"Different Heaven\",\"sort-name\":\"Differ" +
            "ent Heaven\"}}],\"release-group\":{\"id\":\"7ebfa2f9-b985-42c8-9b6a-fb803957e6c4\",\"type-id\":" +
            "\"d6038452-8ee0-3f68-affc-2de9a1ede0b9\",\"primary-type-id\":\"d6038452-8ee0-3f68-affc-2de9a1ede" +
            "0b9\",\"title\":\"Nekozilla (LFZ remix)\",\"primary-type\":\"Single\",\"secondary-types\":[\"Rem" +
            "ix\"],\"secondary-type-ids\":[\"0c60f497-ff81-3818-befd-abfc84a4858b\"]},\"date\":\"2016-11-20\"" +
            ",\"country\":\"XW\",\"release-events\":[{\"date\":\"2016-11-20\",\"area\":{\"id\":\"525d4e18-3d0" +
            "0-31b9-a58b-a146a916de8f\",\"name\":\"[Worldwide]\",\"sort-name\":\"[Worldwide]\",\"iso-3166-1-c" +
            "odes\":[\"XW\"]}}],\"track-count\":1,\"media\":[{\"id\":\"336cc456-bbd7-3486-afb1-24adcb3722d8\"" +
            ",\"position\":1,\"format\":\"Digital Media\",\"track\":[{\"id\":\"e211f807-82ac-4342-af70-84f465" +
            "bc3852\",\"number\":\"1\",\"title\":\"Nekozilla (LFZ remix)\",\"length\":184000}],\"track-count" +
            "\":1,\"track-offset\":0}]}]}]}"

    val JUST_LIKE_GOLD_SPLIT: String =
        "{\"created\":\"2026-12-07T09:40:47.276Z\",\"count\":1,\"offset\":0,\"recordings\":[{\"id\":\"cea" +
            "1c66b-9cd3-409e-a321-7a4c3af785d4\",\"score\":100,\"artist-credit-id\":\"e91b4024-60af-34ed-9833" +
            "-19a9b161baea\",\"title\":\"Just Like Gold (Blaikz & Blackbonez remix)\",\"length\":257379,\"vid" +
            "eo\":null,\"artist-credit\":[{\"joinphrase\":\" feat. \",\"name\":\"Fytch\",\"artist\":{\"id\":" +
            "\"0d13c389-9085-4b6b-84af-59a82639201b\",\"name\":\"Fytch\",\"sort-name\":\"Fytch\",\"aliases\":" +
            "[{\"sort-name\":\"Lo Jacomo, Stéphane\",\"type-id\":\"d4dcd0c0-b341-3612-a332-c0ce797b25cf\",\"n" +
            "ame\":\"Stéphane Lo Jacomo\",\"locale\":null,\"type\":\"Legal name\",\"primary\":null,\"begin-da" +
            "te\":null,\"end-date\":null}]}},{\"name\":\"Naika\",\"artist\":{\"id\":\"c2cd7772-57e2-4561-a302" +
            "-0560617361d6\",\"name\":\"Naika\",\"sort-name\":\"Naika\"}}],\"first-release-date\":\"2016-08-2" +
            "2\",\"releases\":[{\"id\":\"f563e967-3930-4efc-8492-f7464e8af1fe\",\"status-id\":\"4e304316-386d" +
            "-3409-af2e-78857eec5cfe\",\"artist-credit-id\":\"e5f87f32-40d5-3f0b-ad8f-ca8577a1ec14\",\"count" +
            "\":1,\"title\":\"Just Like Gold (Blaikz & BlackBonez remix)\",\"status\":\"Official\",\"artist-c" +
            "redit\":[{\"name\":\"Fytch\",\"artist\":{\"id\":\"0d13c389-9085-4b6b-84af-59a82639201b\",\"name" +
            "\":\"Fytch\",\"sort-name\":\"Fytch\"}}],\"release-group\":{\"id\":\"7c1579a9-7a2d-4cb5-962b-8fd5" +
            "8b880384\",\"type-id\":\"d6038452-8ee0-3f68-affc-2de9a1ede0b9\",\"primary-type-id\":\"d6038452-8" +
            "ee0-3f68-affc-2de9a1ede0b9\",\"title\":\"Just Like Gold (Blaikz & BlackBonez remix)\",\"primary-" +
            "type\":\"Single\",\"secondary-types\":[\"Remix\"],\"secondary-type-ids\":[\"0c60f497-ff81-3818-b" +
            "efd-abfc84a4858b\"]},\"date\":\"2016-08-22\",\"country\":\"XW\",\"release-events\":[{\"date\":\"" +
            "2016-08-22\",\"area\":{\"id\":\"525d4e18-3d00-31b9-a58b-a146a916de8f\",\"name\":\"[Worldwide]\"," +
            "\"sort-name\":\"[Worldwide]\",\"iso-3166-1-codes\":[\"XW\"]}}],\"track-count\":2,\"media\":[{\"i" +
            "d\":\"1768a859-5d8b-31eb-ba9f-5715dff83344\",\"position\":1,\"format\":\"Digital Media\",\"track" +
            "\":[{\"id\":\"d5b24285-b4cc-41bf-96c6-4e7945c121b0\",\"number\":\"1\",\"title\":\"Just Like Gold" +
            " (Blaikz & Blackbonez remix)\",\"length\":257379}],\"track-count\":2,\"track-offset\":0}]}],\"is" +
            "rcs\":[\"GBKQU1683703\"]}]}"

    val FORGET_YOU_FREE_MISMATCH: String =
        "{\"created\":\"2026-12-07T09:40:54.637Z\",\"count\":6987283,\"offset\":0,\"recordings\":[{\"id\"" +
            ":\"0f673b01-0608-4b7a-861e-2ad4a910569e\",\"score\":100,\"artist-credit-id\":\"74e81c04-b9ec-3ec" +
            "6-9bf1-e678650986da\",\"title\":\"Nirvana (LUM!X & Gabry Ponte remix)\",\"length\":145000,\"vide" +
            "o\":null,\"artist-credit\":[{\"name\":\"A7S\",\"artist\":{\"id\":\"bcb31fac-a9ee-49ab-bbfe-36b4a" +
            "4898128\",\"name\":\"A7S\",\"sort-name\":\"A7S\",\"aliases\":[{\"sort-name\":\"A75\",\"name\":\"" +
            "A75\",\"locale\":null,\"type\":null,\"primary\":null,\"begin-date\":null,\"end-date\":null},{\"s" +
            "ort-name\":\"Tidebrink, Alexander\",\"type-id\":\"d4dcd0c0-b341-3612-a332-c0ce797b25cf\",\"name" +
            "\":\"Alexander Tidebrink\",\"locale\":null,\"type\":\"Legal name\",\"primary\":null,\"begin-date" +
            "\":null,\"end-date\":null}]}}],\"first-release-date\":\"2022\",\"releases\":[{\"id\":\"8d4fc48d-" +
            "7b9f-4f8d-b934-963e6ea588cf\",\"status-id\":\"4e304316-386d-3409-af2e-78857eec5cfe\",\"artist-cr" +
            "edit-id\":\"949a7fd5-fe73-3e8f-922e-01ff4ca958f7\",\"count\":3,\"title\":\"Club Sounds: The Ulti" +
            "mate Club Dance Collection, Vol. 98\",\"status\":\"Official\",\"artist-credit\":[{\"name\":\"Var" +
            "ious Artists\",\"artist\":{\"id\":\"89ad4ac3-39f7-470e-963a-56509c546377\",\"name\":\"Various Ar" +
            "tists\",\"sort-name\":\"Various Artists\",\"disambiguation\":\"add compilations to this artist\"" +
            "}}],\"release-group\":{\"id\":\"c1887be0-4dd0-49eb-be00-2fcd41bc502a\",\"type-id\":\"dd2a21e1-0c" +
            "00-3729-a7a0-de60b84eb5d1\",\"primary-type-id\":\"f529b476-6e62-324f-b0aa-1f3e33d313fc\",\"title" +
            "\":\"Club Sounds: The Ultimate Club Dance Collection, Vol. 98\",\"primary-type\":\"Album\",\"sec" +
            "ondary-types\":[\"Compilation\"],\"secondary-type-ids\":[\"dd2a21e1-0c00-3729-a7a0-de60b84eb5d1" +
            "\"]},\"date\":\"2022\",\"country\":\"DE\",\"release-events\":[{\"date\":\"2022\",\"area\":{\"id" +
            "\":\"85752fda-13c4-31a3-bee5-0e5cb1f51dad\",\"name\":\"Germany\",\"sort-name\":\"Germany\",\"iso" +
            "-3166-1-codes\":[\"DE\"]}}],\"track-count\":66,\"media\":[{\"id\":\"3aeaaeb8-6a09-33aa-872c-7509" +
            "e3aef117\",\"position\":1,\"format\":\"CD\",\"track\":[{\"id\":\"dd776de7-52e2-4299-b94e-3222670" +
            "649b5\",\"number\":\"13\",\"title\":\"Nirvana (LUM!X & Gabry Ponte remix)\",\"length\":145000}]," +
            "\"track-count\":22,\"track-offset\":12}]}]}]}"

    val IM_GOOD_BLUE_SPLIT: String =
        "{\"created\":\"2026-12-07T09:41:59.342Z\",\"count\":42,\"offset\":0,\"recordings\":[{\"id\":\"86" +
            "fb333a-cdea-49c4-a159-2547ee8c776a\",\"score\":100,\"artist-credit-id\":\"86fc1333-205d-4159-a3b" +
            "9-2b1090f0b59c\",\"title\":\"I’m Good (Blue)\",\"length\":176053,\"video\":null,\"artist-credit" +
            "\":[{\"joinphrase\":\" & \",\"name\":\"David Guetta\",\"artist\":{\"id\":\"302bd7b9-d012-4360-89" +
            "7a-93b00c855680\",\"name\":\"David Guetta\",\"sort-name\":\"Guetta, David\",\"aliases\":[{\"sort" +
            "-name\":\"David Guette\",\"name\":\"David Guette\",\"locale\":null,\"type\":null,\"primary\":nul" +
            "l,\"begin-date\":null,\"end-date\":null},{\"sort-name\":\"Davie Guetta\",\"name\":\"Davie Guetta" +
            "\",\"locale\":null,\"type\":null,\"primary\":null,\"begin-date\":null,\"end-date\":null},{\"sort" +
            "-name\":\"Guetta, David\",\"name\":\"デヴィッド・ゲッタ\",\"locale\":\"ja\",\"type\":null,\"primary\":nul" +
            "l,\"begin-date\":null,\"end-date\":null},{\"sort-name\":\"Guetta, Pierre David\",\"type-id\":\"d" +
            "4dcd0c0-b341-3612-a332-c0ce797b25cf\",\"name\":\"Pierre David Guetta\",\"locale\":null,\"type\":" +
            "\"Legal name\",\"primary\":null,\"begin-date\":null,\"end-date\":null},{\"sort-name\":\"David Gh" +
            "etta\",\"name\":\"David Ghetta\",\"locale\":null,\"type\":null,\"primary\":null,\"begin-date\":n" +
            "ull,\"end-date\":null}]}},{\"name\":\"Bebe Rexha\",\"artist\":{\"id\":\"db8fad3a-e131-47a1-8782-" +
            "c2ee93708cdd\",\"name\":\"Bebe Rexha\",\"sort-name\":\"Rexha, Bebe\",\"disambiguation\":\"singer" +
            "-songwriter\",\"aliases\":[{\"sort-name\":\"비비 렉사\",\"type-id\":\"1937e404-b981-3cb7-8151-4c86eb" +
            "fc8d8e\",\"name\":\"비비 렉사\",\"locale\":null,\"type\":\"Search hint\",\"primary\":null,\"begin-da" +
            "te\":null,\"end-date\":null},{\"sort-name\":\"Rexha, Bleta\",\"type-id\":\"d4dcd0c0-b341-3612-a3" +
            "32-c0ce797b25cf\",\"name\":\"Bleta Rexha\",\"locale\":null,\"type\":\"Legal name\",\"primary\":n" +
            "ull,\"begin-date\":null,\"end-date\":null}]}}],\"first-release-date\":\"2025-05-23\",\"releases" +
            "\":[{\"id\":\"cef873b0-8605-4295-a5f9-4adff31b7575\",\"status-id\":\"4e304316-386d-3409-af2e-788" +
            "57eec5cfe\",\"artist-credit-id\":\"949a7fd5-fe73-3e8f-922e-01ff4ca958f7\",\"count\":2,\"title\":" +
            "\"Now That’s What I Call Pop!\",\"status\":\"Official\",\"artist-credit\":[{\"name\":\"Various A" +
            "rtists\",\"artist\":{\"id\":\"89ad4ac3-39f7-470e-963a-56509c546377\",\"name\":\"Various Artists" +
            "\",\"sort-name\":\"Various Artists\",\"disambiguation\":\"add compilations to this artist\"}}]," +
            "\"release-group\":{\"id\":\"53e8a848-eece-488d-b24a-ef4a0a2e1bf8\",\"type-id\":\"dd2a21e1-0c00-3" +
            "729-a7a0-de60b84eb5d1\",\"primary-type-id\":\"f529b476-6e62-324f-b0aa-1f3e33d313fc\",\"title\":" +
            "\"Now That’s What I Call Pop!\",\"primary-type\":\"Album\",\"secondary-types\":[\"Compilation\"]" +
            ",\"secondary-type-ids\":[\"dd2a21e1-0c00-3729-a7a0-de60b84eb5d1\"]},\"date\":\"2025-05-23\",\"co" +
            "untry\":\"GB\",\"release-events\":[{\"date\":\"2025-05-23\",\"area\":{\"id\":\"8a754a16-0027-3a2" +
            "9-b6d7-2b40ea0481ed\",\"name\":\"United Kingdom\",\"sort-name\":\"United Kingdom\",\"iso-3166-1-" +
            "codes\":[\"GB\"]}}],\"track-count\":38,\"media\":[{\"id\":\"365bc6d2-c713-42d1-b353-1872b3547ea5" +
            "\",\"position\":2,\"format\":\"CD\",\"track\":[{\"id\":\"a74fcf90-174f-4258-8752-c00fa62ca5a3\"," +
            "\"number\":\"7\",\"title\":\"I’m Good (Blue)\",\"length\":176053}],\"track-count\":19,\"track-of" +
            "fset\":6}]}]}]}"

    val NEVER_GONNA_GIVE_YOU_UP_SPLIT: String =
        "{\"created\":\"2026-12-07T09:42:01.113Z\",\"count\":80,\"offset\":0,\"recordings\":[{\"id\":\"81" +
            "be9d8b-888f-4af2-9eb4-415f5090855c\",\"score\":100,\"artist-credit-id\":\"21a6d44a-e5f3-3467-947" +
            "5-669857b4c76e\",\"title\":\"Never Gonna Give You Up\",\"length\":174000,\"disambiguation\":\"pa" +
            "rt of “Dancemania Super Classics 3” DJ-mix\",\"video\":null,\"artist-credit\":[{\"name\":\"Rick " +
            "Astley\",\"artist\":{\"id\":\"db92a151-1ac2-438b-bc43-b82e149ddd50\",\"name\":\"Rick Astley\",\"" +
            "sort-name\":\"Astley, Rick\",\"disambiguation\":\"English singer, songwriter and radio personali" +
            "ty\",\"aliases\":[{\"sort-name\":\"Rick Asley\",\"type-id\":\"1937e404-b981-3cb7-8151-4c86ebfc8d" +
            "8e\",\"name\":\"Rick Asley\",\"locale\":null,\"type\":\"Search hint\",\"primary\":null,\"begin-d" +
            "ate\":null,\"end-date\":null},{\"sort-name\":\"Rick Ashley\",\"type-id\":\"1937e404-b981-3cb7-81" +
            "51-4c86ebfc8d8e\",\"name\":\"Rick Ashley\",\"locale\":null,\"type\":\"Search hint\",\"primary\":" +
            "null,\"begin-date\":null,\"end-date\":null},{\"sort-name\":\"Astley, Richard Paul\",\"type-id\":" +
            "\"d4dcd0c0-b341-3612-a332-c0ce797b25cf\",\"name\":\"Richard Paul Astley\",\"locale\":null,\"type" +
            "\":\"Legal name\",\"primary\":null,\"begin-date\":null,\"end-date\":null},{\"sort-name\":\"Spats" +
            "ley, Dick\",\"type-id\":\"894afba6-2816-3c24-8072-eadb66bd04bc\",\"name\":\"Dick Spatsley\",\"lo" +
            "cale\":null,\"type\":\"Artist name\",\"primary\":null,\"begin-date\":null,\"end-date\":null},{\"" +
            "sort-name\":\"RickAstleyVEVO\",\"type-id\":\"1937e404-b981-3cb7-8151-4c86ebfc8d8e\",\"name\":\"R" +
            "ickAstleyVEVO\",\"locale\":null,\"type\":\"Search hint\",\"primary\":null,\"begin-date\":null,\"" +
            "end-date\":null}]}}],\"first-release-date\":\"2000-03-08\",\"releases\":[{\"id\":\"6e354098-4ffa" +
            "-468a-ab77-978ac15c2c84\",\"status-id\":\"4e304316-386d-3409-af2e-78857eec5cfe\",\"artist-credit" +
            "-id\":\"949a7fd5-fe73-3e8f-922e-01ff4ca958f7\",\"count\":1,\"title\":\"Dancemania Super Classics" +
            " 3\",\"status\":\"Official\",\"artist-credit\":[{\"name\":\"Various Artists\",\"artist\":{\"id\"" +
            ":\"89ad4ac3-39f7-470e-963a-56509c546377\",\"name\":\"Various Artists\",\"sort-name\":\"Various A" +
            "rtists\",\"disambiguation\":\"add compilations to this artist\"}}],\"release-group\":{\"id\":\"e" +
            "c4f6214-9bda-3f8d-8819-18332d95cf5d\",\"type-id\":\"dd2a21e1-0c00-3729-a7a0-de60b84eb5d1\",\"pri" +
            "mary-type-id\":\"f529b476-6e62-324f-b0aa-1f3e33d313fc\",\"title\":\"Dancemania Super Classics 3" +
            "\",\"primary-type\":\"Album\",\"secondary-types\":[\"Compilation\",\"DJ-mix\"],\"secondary-type-" +
            "ids\":[\"dd2a21e1-0c00-3729-a7a0-de60b84eb5d1\",\"0d47f47a-3fe5-3d69-ac9d-d566c23968bf\"]},\"dat" +
            "e\":\"2000-03-08\",\"country\":\"JP\",\"release-events\":[{\"date\":\"2000-03-08\",\"area\":{\"i" +
            "d\":\"2db42837-c832-3c27-b4a3-08198f75693c\",\"name\":\"Japan\",\"sort-name\":\"Japan\",\"iso-31" +
            "66-1-codes\":[\"JP\"]}}],\"track-count\":26,\"media\":[{\"id\":\"4aab1a8b-07fd-3bdc-8390-7cca56a" +
            "1270e\",\"position\":1,\"format\":\"CD\",\"track\":[{\"id\":\"e73ed9d4-3b15-3abd-9bc2-8ee2e82f1e" +
            "73\",\"number\":\"1\",\"title\":\"Never Gonna Give You Up\",\"length\":174000}],\"track-count\":" +
            "26,\"track-offset\":0}]}]}]}"

    val STARLIGHT_PRIMARY: String =
        "{\"created\":\"2026-12-07T09:42:08.116Z\",\"count\":43,\"offset\":0,\"recordings\":[{\"id\":\"8f" +
            "cf3f8a-104a-4e42-a3e6-ae5759e98f2b\",\"score\":100,\"artist-credit-id\":\"841fa710-5ff2-3f25-9cb" +
            "4-ca0e2e25bea9\",\"title\":\"Starlight\",\"disambiguation\":\"live, 2012-09-30: Roundhouse, Lond" +
            "on, England\",\"video\":true,\"artist-credit\":[{\"name\":\"Muse\",\"artist\":{\"id\":\"9c9f1380" +
            "-2516-4fc9-a3e6-f9f61941d090\",\"name\":\"Muse\",\"sort-name\":\"Muse\",\"disambiguation\":\"UK " +
            "rock band\",\"aliases\":[{\"sort-name\":\"Rocket Baby Dolls\",\"type-id\":\"894afba6-2816-3c24-8" +
            "072-eadb66bd04bc\",\"name\":\"Rocket Baby Dolls\",\"locale\":\"en\",\"type\":\"Artist name\",\"p" +
            "rimary\":null,\"begin-date\":\"1996-01\",\"end-date\":\"1998\"},{\"sort-name\":\"Muse\",\"type-i" +
            "d\":\"894afba6-2816-3c24-8072-eadb66bd04bc\",\"name\":\"Muse\",\"locale\":\"en\",\"type\":\"Arti" +
            "st name\",\"primary\":true,\"begin-date\":null,\"end-date\":null},{\"sort-name\":\"ミューズ\",\"type" +
            "-id\":\"894afba6-2816-3c24-8072-eadb66bd04bc\",\"name\":\"ミューズ\",\"locale\":\"ja\",\"type\":\"Ar" +
            "tist name\",\"primary\":true,\"begin-date\":null,\"end-date\":null}]}}],\"first-release-date\":" +
            "\"2012\",\"releases\":[{\"id\":\"fecb51e0-a925-420e-b09d-ed141651eab4\",\"status-id\":\"1156806e" +
            "-d06a-38bd-83f0-cf2284a808b9\",\"artist-credit-id\":\"841fa710-5ff2-3f25-9cb4-ca0e2e25bea9\",\"c" +
            "ount\":2,\"title\":\"Live at iTunes Festival 2012\",\"status\":\"Bootleg\",\"artist-credit\":[{" +
            "\"name\":\"Muse\",\"artist\":{\"id\":\"9c9f1380-2516-4fc9-a3e6-f9f61941d090\",\"name\":\"Muse\"," +
            "\"sort-name\":\"Muse\",\"disambiguation\":\"UK rock band\"}}],\"release-group\":{\"id\":\"c272d6" +
            "d8-85c2-40ec-a7bb-0ea90f57c8ff\",\"type-id\":\"6fd474e2-6b58-3102-9d17-d6f7eb7da0a0\",\"primary-" +
            "type-id\":\"f529b476-6e62-324f-b0aa-1f3e33d313fc\",\"title\":\"Live at iTunes Festival 2012\",\"" +
            "primary-type\":\"Album\",\"secondary-types\":[\"Live\"],\"secondary-type-ids\":[\"6fd474e2-6b58-" +
            "3102-9d17-d6f7eb7da0a0\"]},\"date\":\"2012\",\"country\":\"RU\",\"release-events\":[{\"date\":\"" +
            "2012\",\"area\":{\"id\":\"1f1fc3a4-9500-39b8-9f10-f0a465557eef\",\"name\":\"Russia\",\"sort-name" +
            "\":\"Russia\",\"iso-3166-1-codes\":[\"RU\"]}}],\"track-count\":32,\"media\":[{\"id\":\"b480f44a-" +
            "3054-3385-9ca6-27e31fc6ca3e\",\"position\":2,\"format\":\"DVD-Video\",\"track\":[{\"id\":\"1032b" +
            "23d-01c8-41aa-bb6c-7ad01dad36ee\",\"number\":\"15\",\"title\":\"Starlight\"}],\"track-count\":16" +
            ",\"track-offset\":14}]}]}]}"

    val DAFT_REMIX_FREE: String =
        "{\"created\":\"2026-12-07T09:42:19.583Z\",\"count\":12946701,\"offset\":0,\"recordings\":[{\"id" +
            "\":\"fff54e9d-190b-4b5c-9cf7-153c69cd1a46\",\"score\":100,\"artist-credit-id\":\"9c645c5a-554c-4" +
            "d59-bece-cd9d351de68e\",\"title\":\"Around the World (Daft Punk remix)\",\"length\":215000,\"vid" +
            "eo\":null,\"artist-credit\":[{\"name\":\"T7ES\",\"artist\":{\"id\":\"91f9c96b-1f06-4c44-8360-eaa" +
            "babab072a\",\"name\":\"Tom 7\",\"sort-name\":\"Tom 7\",\"aliases\":[{\"sort-name\":\"Tom 7 Enter" +
            "tainment System\",\"name\":\"Tom 7 Entertainment System\",\"locale\":null,\"type\":null,\"primar" +
            "y\":null,\"begin-date\":null,\"end-date\":null}]}}],\"first-release-date\":\"2020-10-11\",\"rele" +
            "ases\":[{\"id\":\"32f44655-23b0-4886-a957-211d5bf3fe34\",\"status-id\":\"4e304316-386d-3409-af2e" +
            "-78857eec5cfe\",\"artist-credit-id\":\"9c645c5a-554c-4d59-bece-cd9d351de68e\",\"count\":1,\"titl" +
            "e\":\"Around the World\",\"status\":\"Official\",\"artist-credit\":[{\"name\":\"T7ES\",\"artist" +
            "\":{\"id\":\"91f9c96b-1f06-4c44-8360-eaababab072a\",\"name\":\"Tom 7\",\"sort-name\":\"Tom 7\"}}" +
            "],\"release-group\":{\"id\":\"a2c663e1-920b-4057-be92-ec46582447c5\",\"type-id\":\"d6038452-8ee0" +
            "-3f68-affc-2de9a1ede0b9\",\"primary-type-id\":\"d6038452-8ee0-3f68-affc-2de9a1ede0b9\",\"title\"" +
            ":\"Around the World\",\"primary-type\":\"Single\"},\"track-count\":1,\"media\":[{\"id\":\"cbf050" +
            "ca-f0b0-364e-a91a-e8e53da67abc\",\"position\":1,\"format\":\"Digital Media\",\"track\":[{\"id\":" +
            "\"2b90db27-acbc-49b3-9e04-eb33727291bf\",\"number\":\"1\",\"title\":\"Around the World (Daft Pun" +
            "k remix)\",\"length\":215000}],\"track-count\":1,\"track-offset\":0}]}]}]}"

    val TEQUILA_IN_MY_CUP_FREE: String =
        "{\"created\":\"2026-12-07T13:43:30.041Z\",\"count\":5918079,\"offset\":0,\"recordings\":[{\"id\":" +
            "\"9e8ace88-5937-4b9f-8bbc-2d468af0c000\",\"score\":100,\"artist-credit-id\":\"8bf2fd81-df21-41ab" +
            "-8c71-cf49c749c927\",\"title\":\"Tequila\",\"length\":34986,\"video\":null,\"artist-credit\":[{" +
            "\"name\":\"- J.-M. Maurer\",\"artist\":{\"id\":\"746ffb23-d0a6-44ac-8c38-ba9a1deccdf5\",\"name\":" +
            "\"- J.-M. Maurer\",\"sort-name\":\"- J.-M. Maurer\"}}],\"releases\":[{\"id\":\"8d547b2e-f955-49a" +
            "c-8d8a-f1cb3141ae2a\",\"status-id\":\"4e304316-386d-3409-af2e-78857eec5cfe\",\"artist-credit-id\"" +
            ":\"03983a38-e646-4071-adb1-cc4c7b333590\",\"count\":1,\"title\":\"flût'issimo vol 1\",\"status\":" +
            "\"Official\",\"artist-credit\":[{\"name\":\"T. Alla - M.Bouny - A. Lapeyre - E. Le Mouton - Didi" +
            "er Lonca - J.-M. Maurer - Ch. Poinstaud\",\"artist\":{\"id\":\"f6343da3-f6fa-4e08-b3c9-c43ea1eac" +
            "911\",\"name\":\"T. Alla - M.Bouny - A. Lapeyre - E. Le Mouton - Didier Lonca - J.-M. Maurer - C" +
            "h. Poinstaud\",\"sort-name\":\"T. Alla - M.Bouny - A. Lapeyre - E. Le Mouton - Didier Lonca - J." +
            "-M. Maurer - Ch. Poinstaud\"}}],\"release-group\":{\"id\":\"0eb8243f-8191-406d-bf88-87a434f90b1e" +
            "\",\"type-id\":\"dd2a21e1-0c00-3729-a7a0-de60b84eb5d1\",\"primary-type-id\":\"f529b476-6e62-324f" +
            "-b0aa-1f3e33d313fc\",\"title\":\"flût'issimo vol 1\",\"primary-type\":\"Album\",\"secondary-type" +
            "s\":[\"Compilation\"],\"secondary-type-ids\":[\"dd2a21e1-0c00-3729-a7a0-de60b84eb5d1\"]},\"track" +
            "-count\":39,\"media\":[{\"id\":\"2f85454d-b655-32f0-b7cb-3ba202ba5cb2\",\"position\":1,\"format\"" +
            ":\"CD\",\"track\":[{\"id\":\"3eff14a3-7717-422a-99bf-99da7cca2345\",\"number\":\"20\",\"title\":" +
            "\"Tequila\",\"length\":34986}],\"track-count\":39,\"track-offset\":19}]}]}]}"
}
