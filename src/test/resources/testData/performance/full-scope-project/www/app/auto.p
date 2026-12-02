# Тестовый комментарий
# Тестовый комментарий

# Тестовый комментарий
# Тестовый комментарий
@field_238[]
^field_2927[]
$result[
	$.field_686(false)
]

^if(def $form:field_786 && $self.[field_2928$form:field_786] is 'junction'){
	$result[
		$.field_686(true)
		$.data[^self.[field_2928$form:field_786][]]
	]
}


# Тестовый комментарий
@field_2927[]
^if(def $test_user && !$TestType_2886.field_674){
	^field_2101{
		$TestType_2886[^field_2879[$test_user]]
	}
}


@field_2933[]
$result[
	$.field_1760[$test_user]
	$.field_2934[^date::now[]]
	$.field_2935[^string:sql{select now()}]
	^connect[$TestType_2362.field_2936]{
		$.field_2937[^table::sql{show databases}]
	}
]


@field_2938[]
$result[
	$.field_674[$TestType_2886.field_674]
	$.field_697[$TestType_2886.field_697]
	$.field_682[$TestType_2886.field_682]
	$.field_2621[$TestType_2886.field_2621]
	$.name[^if(def $TestType_2886.field_682 || def $TestType_2886.field_2621){${TestType_2886.field_682} ${TestType_2886.field_2621}}{$TestType_2886.field_674}]
	$.field_2893($can_edit)
]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2948[]
^field_2101{
	$field_2949[^table::sql{
		select distinct field_2269 AS id
		from field_1785
		where
			field_2269 > 0
			AND field_2320 = 0
			AND field_690 > 0
			AND (
				($TestType_2886.field_2900)
				^if($TestType_2886.field_2895){OR field_2373 = 1 OR field_2177 = 1}{OR field_2373 = 1}
			)
	}]
}
$result[^hash::create[]]
^if(!$field_2949){^return[$result]}

^field_2272{
	$field_2950[^table::sql{
		select id, name
		from field_2273
		where id in (^field_2949.menu{$field_2949.id}[,])
		order by TRIM(name)
	}]
}
^field_2950.menu{
	$result.[^result._count[]][
		$.id($field_2950.id)
		$.name[$field_2950.name]
	]
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2954[]
^field_2101{
	$field_2949[^table::sql{
		select distinct td.id, td.title AS name
		from
			field_2182 AS m,
			field_2703 AS td
		where
			m.field_2205 > 0
			AND td.id = m.field_2205
			AND TRIM(td.title) != ''
			AND m.field_2159 in (
				select id
				from field_1785
				where
					field_2320 = 0
					AND field_690 > 0
					AND (
						($TestType_2886.field_2900)
						^if($TestType_2886.field_2895){OR field_2373 = 1 OR field_2177 = 1}{OR field_2373 = 1}
					)
			)
		order by TRIM(td.title)
	}]
}
$result[^hash::create[]]
^field_2949.menu{
	$result.[^result._count[]][
		$.id($field_2949.id)
		$.name[$field_2949.name]
	]
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2965[]
^field_2101{
	$field_2949[^table::sql{
		select distinct m.field_2175 AS id, concat(p.field_2621, ' ', p.field_682) AS name
		from
			field_2182 AS m,
			field_1975.field_1805 AS p
		where
			m.field_2175 is not null
			AND p.field_674 = m.field_2175
			AND m.field_2159 in (
				select id
				from field_1785
				where
					field_2320 = 0
					AND field_690 > 0
					AND (
						($TestType_2886.field_2900)
						^if($TestType_2886.field_2895){OR field_2373 = 1 OR field_2177 = 1}{OR field_2373 = 1}
					)
			)
		order by p.field_2621, p.field_682
	}]
	$field_2966[^table::sql{
		select field_674 AS id, concat(field_2621, ' ', field_682) AS name
		from field_1975.field_1805
		where
			field_2003 = 0
			AND field_674 is not null
			AND field_674 != ''
		order by field_2621, field_682
	}]
}

$field_2967[^field_2968[]]
$result[
	$.field_2960[^field_2969[$field_2949]]
	$.all[^field_2969[$field_2966]]
	$.field_756[$field_2967.field_756]
	$.field_2950[$field_2967.field_2950]
]


# Тестовый комментарий
@field_2969[field_2949][locals]
$result[^hash::create[]]
^field_2949.menu{
	$result.[^result._count[]][
		$.id[$field_2949.id]
		$.name[^field_2949.name.trim[]]
	]
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2968[][locals]
$result[
	$.field_756[^hash::create[]]
	$.field_2950[^hash::create[]]
]
^connect[$MAIN:TestType_2362.field_2991]{
	$field_756[^field_2880[]]
	^if(!$field_756){^return[$result]}

	^rem{Тестовый комментарий: field_2992 field_2976 field_2978 field_2993 field_2994, field_2995 field_120 field_2996}
	$users[^table::sql{
		select
			o.field_2001 AS field_1907,
			p.field_674,
			concat(p.field_2621, ' ', p.field_682) AS name
		from
			field_1975.field_1999 AS o,
			field_1975.field_1805 AS p
		where
			o.field_2001 in (^field_756.foreach[k;v]{$k}[,])
			AND o.field_2002 = 1272
			AND p.field_697 = o.field_2000
			AND p.field_2003 = 0
	}]
}
$field_2997[^hash::create[]]
^users.menu{
	^if(!^field_2997.contains[$users.field_1907]){
		$field_2997.[$users.field_1907][^table::create{field_674}]
	}
	^field_2997.[$users.field_1907].append{$users.field_674}
	$result.field_2950.[$users.field_674][^users.name.trim[]]
}
^field_756.foreach[k;v]{
	$field_2998[$field_2997.[$k]]
	^if($field_2998){
		$field_2722[^hash::create[]]
		^field_2998.menu{
			$field_2722.[^field_2722._count[]][$field_2998.field_674]
		}
		$result.field_756.[^result.field_756._count[]][
			$.id[$k]
			$.name[$v.name]
			$.field_2722[$field_2722]
		]
	}
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3005[]
^field_2101{
	$data[^get_user_items[]]
}
$list[^hash::create[]]
^data.list.foreach[k;v]{
	$first[$v.items.0]
	$list.[^list._count[]][
		$.field_2132[$v.field_2132]
		$.name[$v.name]
		$.field_2600($v.field_2600)
		$.type[^if($v.field_2156 eq 'field_2579'){field_2579}($v.field_2600){field_1797}{field_1971}]
		$.field_2136[^if(def $first.field_2136){^first.field_2136.sql-string[]}]
		$.field_690[$v.field_3006]
		$.field_2531($v.field_2531)
		$.field_3007($v.field_3007)
		$.field_2529($v.field_2529)
		$.field_3008($v.field_3008)
		$.field_751[$v.field_751]
		$.users[^field_3009[$v.users;$v.field_2447;field_2840]]
		$.field_2841[^field_3010[$v.items]]
		$.field_3011[^field_3009[$v.users;$v.field_2447;field_56]]
		^if(def $v.field_2710){$.field_2710[$v.field_2710]}
		^if($v.field_2542 eq 'field_3012' || $v.field_2542 eq 'field_3013'){$.field_3014[$v.field_2542]}
		$.field_2289[$v.field_2289]
	]
}
$result[
	$.field_3015($data.field_3015)
	$.limit($data.limit)
	$.list[$list]
]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3010[items][locals]
$field_3031[^hash::create[]]
$result[
	$.field_3031[$field_3031]
	$.field_2579[^hash::create[]]
]
$field_3032[^table::create{uuid}]
^items.foreach[;m]{
	^if(def $m.uuid){^field_3032.append{$m.uuid}}
}
^if(!$field_3032){^return[$result]}
^field_2101{
	$field_2949[^table::sql{
		select field_3033, field_697
		from field_3020
		where field_2130 in (^field_3032.menu{'$field_3032.uuid'}[,])
		group by field_697
	}]
}
^field_2949.menu{
	$field_3031.[^field_3031._count[]][
		$.name[$field_2949.field_3033]
		$.href[https://field_848.field_1859.field_1205/field_1805/$field_2949.field_697]
		$.field_697[$field_2949.field_697]
	]
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3044[]
^if(!def $form:uid){^return[$.field_687[uid field_1209 field_2637]]}
^field_2101{
	$item[^get_item[$.[field_2132][$form:uid] $.field_2799(1)]]
}
^if(!$item){^return[$.field_687[field_3036 field_1209 field_3045 field_1390 field_2988 field_2872]]}

$first[$item.items.0]

$field_1605[]
$field_3046[]
$field_3047[^hash::create[]]
$field_3047.field_2401[1]
$field_3047.field_3048[1]
$field_3047.field_3049[1]
$field_3047.field_3050[1]
$field_3047.field_3051[1]
$field_3052[^hash::create[]]
$field_3052.field_3053[1]
$field_3052.field_3054[1]
$field_3052.field_2847[1]
$field_3052.field_3055[1]
$field_3052.field_3056[1]
$field_1606[]
^if($first){
	^first.files.foreach[;f]{
		$field_3057[^f.field_2141.lower[]]
		^if(!def $field_1605 && ^field_3047.contains[$field_3057]){
			$field_1605[^field_2379[${f.id}.${f.field_2141};1]]
			$field_3046[field_1605]
		}
		^if(!def $field_1606 && ^field_3052.contains[$field_3057]){
			$field_1606[^field_2379[${f.id}.${f.field_2141};1]]
		}
	}
}
^rem{Тестовый комментарий: field_3040 field_3058; field_3059 field_3060, field_3061 field_91 field_3040 field_2988}
^if(!def $field_1605 && def $field_1606){
	$field_1605[$field_1606]
	$field_3046[field_1606]
}

# Тестовый комментарий
$item[^enrich_item[$item]]
$field_3064[$item.field_3064]
$field_3065($item.field_3065)
$field_2407[^hash::create[]]
^if($first){
	^first.files.foreach[;f]{
		^if(!$field_2407 && $f.field_2431){
			$field_2407[^field_3066[$f.sourcePath]]
		}
	}
}

# Тестовый комментарий
# Тестовый комментарий
$field_3077(0)
^if($field_3065){
	$field_3078[^math:md5[$field_3064]]
	^field_2101{
		$field_309(^int:sql{
			select count(*) from field_3079
			where field_3080 = ^item.id.format[%.field_3081]
				and field_697 = '^taint[sql][$TestType_2886.field_697]'
				and field_3078 = '^taint[sql][$field_3078]'
		})
	}
	$field_3077(^if($field_309){0}{1})
}

$result[
	$.field_2132[$item.field_2132]
	$.name[$item.name]
	$.field_2600($item.field_2600)
	$.field_3008($item.field_3008)
	$.field_2136[^if(def $first.field_2136){^first.field_2136.sql-string[]}]
	$.field_690[$first.field_690]
	$.field_3082[^field_3083[$item.field_2289]]
	$.field_3084[^field_3085[$item]]
	$.field_1899[^field_3086[$item]]
	$.users[^field_3009[$item.users;$item.field_2447;field_2840]]
	$.field_2841[^field_3010[$item.items]]
	$.field_3011[^field_3009[$item.users;$item.field_2447;field_56]]
	$.field_1605[$field_1605]
	$.field_3046[$field_3046]
	$.field_3065($field_3065)
	$.field_3077($field_3077)
	$.field_3064[$field_3064]
	$.field_3087(^field_2407._count[] > 0)
	$.field_2407[$field_2407]
]

^if($item.sections){
	$result.sections[$item.sections]
	$result.field_3088($item.field_3088)
}


# Тестовый комментарий
@enrich_item[item][locals]
$result[$item]
^if(!$item){^return[$result]}
$item.field_3064[^item_text[$item]]
$item.field_3065(0)
$item.field_3088(false)
^item.delete[sections]
^if(def $item.field_3064 && $item.field_3064 ne ''){
	^rem{Тестовый комментарий: field_3094 field_3095 field_3096 field_3097 field_2563 .lower[]: field_92 field_3098 field_3099 field_3100 field_3101 TestType_3102}
	$field_3103[^item.field_3064.trim[]]
	$item.field_3065(1)
	^if($field_3103 eq 'field_171' || $field_3103 eq 'TestType_3104'){$item.field_3065(0)}
	^if($field_3103 eq 'field_3105' || $field_3103 eq 'TestType_3106'){$item.field_3065(0)}
}
$first[$item.items.0]
^if($item.field_3065 && $first.files){
	^first.files.foreach[k;v]{
		^if(def $v.sourcePath && -f $v.sourcePath){
			$TestReport[^TestReport::create[$v.sourcePath]]
			$item.sourcePath[$v.sourcePath]
			^if($TestReport.hasSections){
				$item.sections[$TestReport.formattedSections]
				$item.field_3088($MAIN:can_edit)
				^if(!$item.field_3088){
					$field_3107[^item.users.select[;field_3108]($field_3108.field_2176)]
					$field_3107[^field_3107.at[first]]
					$item.field_3088(def $MAIN:test_user && $field_3107.field_2175 eq $MAIN:test_user)
				}
			}
		}
	}
}


# Тестовый комментарий
# Тестовый комментарий
@item_text[item][locals]
$result[]
$first[$item.items.0]
^if(!$first){^return[$result]}
^first.files.foreach[;f]{
	^if(!def $result && $f.field_2529){
		$result[^field_3112[$f.field_2377]]
	}
	^if((!def $result || $result eq '') && $f.field_2431){
		$result[^field_3113[$f.sourcePath]]
	}
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3123[]
$result[$.field_686(false)]
^if(!def $form:uid){^return[$result]}

^field_2101{
	$item[^get_item[$.[field_2132][$form:uid] $.field_2799(1)]]
}
^if(!$item){^return[$result]}

^rem{Тестовый комментарий: field_3124 field_3061 field_3125 field_3126 (1/-1); field_3120 field_1209 field_3119}
$field_3116(^form:field_3116.int(0))
^if($field_3116 != 1 && $field_3116 != -1){^return[$result]}
$field_175[^form:field_175.trim[]]

^rem{Тестовый комментарий: md5 field_3127 field_114 — field_2643 field_3128 field_3129 field_3130 field_3131}
$field_3078[]
$field_3132[^item_text[$item]]
^if(def $field_3132 && $field_3132 ne ''){
	$field_3078[^math:md5[$field_3132]]
}

^rem{Тестовый комментарий: field_3133 field_3134 field_3074 field_107 field_3075 field_114 field_3135 — field_3136 field_3126 field_1210 field_3137}
^if(def $field_3078 && $field_3078 ne ''){
	^field_2101{
		$field_309(^int:sql{
			select count(*) from field_3079
			where field_3080 = ^item.id.format[%.field_3081]
				and field_697 = '^taint[sql][$TestType_2886.field_697]'
				and field_3078 = '^taint[sql][$field_3078]'
		})
	}
	^if($field_309){^return[$.field_686(false) $.field_687[TestType_3138 field_2673 field_3139 field_1217 field_114]]}
}

^field_2101{
	^void:sql{
		INSERT INTO
			field_3079
		SET
			field_3080 = '^taint[sql][$item.id]',
			field_2530 = '^taint[sql][$item.field_2132]',
			field_697 = '^taint[sql][$TestType_2886.field_697]',
			field_674 = '^taint[sql][$TestType_2886.field_674]',
			field_3140 = '$field_3116',
			^if(def $field_3078 && $field_3078 ne ''){field_3078 = '^taint[sql][$field_3078]',}
			^if($field_3116 == -1){field_175 = '^taint[sql][$field_175]',}
			field_3141 = '^taint[sql][$env:REMOTE_ADDR]',
			field_3142 = '^taint[sql][$env:HTTP_USER_AGENT]'
	}
}

^rem{Тестовый комментарий: field_3143 field_1391 «field_93 field_2476» — field_3061 field_1210 field_3144}
^if($field_3116 == -1 && !$MAIN:TestType_3145){
	$field_24[https://reports.field_1859.field_1205/item/$form:uid]
	$text[$field_24^#0A^#0A${TestType_2886.field_682} ${TestType_2886.field_2621}:^#0A$field_175]
	^mail:send[
		$.from[$TestType_2886.field_682 $TestType_2886.field_2621 <$TestType_2886.field_1874>]
		$.field_407[test@example.com, test@example.com]
		$.field_2490[test@example.com]
		$.field_693[TestType_3146 field_64: field_93 field_2476]
		$.text[$text]
	]
}
$result[$.field_686(true)]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3166[]
$result[$.field_686(false)]
^if(!def $form:uid){^return[$.field_687[uid field_1209 field_2637]]}
$field_1874[^form:field_1874.trim[]]
$field_1874[^field_1874.lower[]]
^if(!def $field_1874 || $field_1874 eq ''){^return[$.field_687[field_1874 field_1209 field_2637]]}

^field_2101{
	$item[^get_item[$.[field_2132][$form:uid] $.field_2799(1)]]
}
^if(!$item){^return[$.field_687[field_3036 field_1209 field_3045 field_1390 field_2988 field_2872]]}
^if(!$item.field_3008){^return[$.field_687[field_2988 field_2872]]}

^rem{Тестовый комментарий: field_3167 field_109 field_92 field_3168 field_3169: field_1874 + field_3018 field_64 (field_2401)}
$field_3170[
	$.field_1874[$field_1874]
	$.items[^hash::create[]]
]
^item.items.foreach[;m]{
	^m.files.foreach[;f]{
		^if(^field_3171[$f.field_2141]){
			$field_3170.items.[$m.uuid][
				$.uid[^math:uuid[]]
				$.name[$item.name]
				$.field_3172[$item.field_2132]
				$.field_2146[$f.id]
				$.field_2159[$m.uuid]
				$.field_1791[$m.field_2136]
				$.field_690[$m.field_690]
			]
		}
	}
}

$data[^TestApi:field_47[https://test.com;;^json:string[$field_3170]]]
^if(!$data.field_686 || !def $data.field_1892 || ^data.field_1892._count[] == 0){
	^return[
		$.field_686(true)
		$.exists(false)
	]
}

^rem{Тестовый комментарий: field_1892 field_3173 field_109 hash {id: {...}} — field_3174 field_3175 field_3155}
$field_1805[]
^data.field_1892.foreach[k;v]{
	^if(!def $field_1805){$field_1805[$v]}
}
^rem{Тестовый комментарий: field_3176 field_2563 id — field_3177 (field_3024 field_3178 field_3135) → field_3179, field_1211 field_2988}
^if(!def $field_1805 || !def $field_1805.id || $field_1805.id eq ''){
	^return[
		$.field_686(true)
		$.exists(false)
	]
}

$result[
	$.field_686(true)
	$.exists(true)
	$.field_1805[
		$.name[$field_1805.name]
		$.id[$field_1805.id]
		$.href[https://field_848.field_1859.field_1205/field_1805/$field_1805.id]
	]
]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3192[field_2141][locals]
$field_3057[^field_2141.lower[]]
$result(^switch[$field_3057]{
	^case[field_2401;field_3048;field_3049;field_3050;field_3051]{1}
	^case[field_3053;field_3054;field_2847;field_3055;field_3056]{1}
	^case[DEFAULT]{0}
})


@field_3171[field_2141][locals]
$field_3057[^field_2141.lower[]]
$result(^switch[$field_3057]{
	^case[field_2401;field_3048;field_3049;field_3050;field_3051]{1}
	^case[DEFAULT]{0}
})


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3200[uid][locals]
$result[^hash::create[]]
^if(!def $uid){^return[$result]}
^field_2101{
	$item[^get_item[$.[field_2132][$uid] $.field_2799(1)]]
}
^if(!$item){^return[$result]}
^if(!$item.field_3008){^return[$result]}
$result[^enrich_item[$item]]


# Тестовый комментарий
@save_item[][locals]
$result[$.field_686(false)]
^try{
	$json[^json:parse[^taint[as-is][$request:body];$.array[hash]]]
}{
	$field_46.field_348(true)
}
^if(!($json is 'hash') ||
	!($json.field_2276 is 'int' || $json.field_2276 is 'double' || $json.field_2276 is 'string') ||
	!($json.field_2722 is 'hash') || !($json.field_3011 is 'hash') ||
	!($json.field_3207 is 'hash') || !($json.field_2388 is 'hash')){
	^return[$.field_686(false) $.field_687[field_3208 field_3209 field_3004]]
}
$field_3210[^table::create{name
field_2722
field_3011
field_3207
field_2388}]
^field_3210.menu{
	$items[$json.[$field_3210.name]]
	^items.foreach[;field_2844]{
		^if(!($field_2844 is 'string')){^return[$.field_686(false) $.field_687[field_3208 field_3209 field_3004]]}
	}
}
^if(^json.contains[definitions] && !($json.definitions is 'hash')){
	^return[$.field_686(false) $.field_687[field_3208 field_3211]]
}
$item[^field_3200[$form:uid]]
^if(!$item){^return[$.field_686(false) $.field_687[field_2988 field_2872]]}
^if(^json.contains[definitions]){
	^if(!$item.field_3088){
		^return[$.field_686(false) $.field_687[field_2988 field_2872 field_1219 field_3212 field_3213]]
	}{
		$TestReport[^TestReport::create[]]
		^TestReport.definitions.foreach[k;v]{
			^continue(!$v.field_66 || !$v.field_65)
			$text[$json.definitions.[$k]]
			$text[^text.trim[]]
			^if(!def $text || ^text.length[] < 3){
				^return[$.field_686(false) $.field_687[field_3214 field_1209 field_1216 field_3215 field_3213]]
			}
		}
	}
}

$field_2276(^json.field_2276.int(0))
^if($field_2276 != 0){
	^field_2101{
		$field_2273[^field_2882[$field_2276;$MAIN:test_user]]
	}
	^if(!^field_2273.locate[id;$field_2276]){^return[$.field_687[field_3216 field_3217]]}
}
^field_2101{
	^void:sql{
		update field_1785
		set field_2269 = $field_2276
		where id = ^item.id.format[%.field_3081]
	}
}
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий

^rem{Тестовый комментарий: field_2964 field_1214 field_3004 (field_3230 field_3231 field_3232 — field_3233 field_3234 field_2976 field_3235)}
$field_2722[^table::create{field_674}]
^json.field_2722.foreach[;field_674]{
	$field_674[^field_674.trim[]]
	^if(def $field_674){^field_2722.append{$field_674}}
}

^rem{Тестовый комментарий: field_2964 field_3236 field_3219 (field_3220=0) — field_2987 field_1209 field_3237/field_1209 field_3238}
$field_3031[^hash::create[]]
^item.users.foreach[k;v]{
	^if($v.type eq 'field_2840' && def $v.field_2175){$field_3031.[$v.field_2175][]}
}

^field_2101{
	^rem{Тестовый комментарий: field_2673 field_3239 (field_3220=1) field_3240 field_3076 field_64}
	$field_3241[^table::sql{
		select id, field_2175
		from field_2182
		where field_2159 = ^item.id.format[%.field_3081] and field_3220 = 1 and field_2175 is not null
	}]
	$field_3242[^hash::create[]]
	^field_3241.menu{$field_3242.[$field_3241.field_2175][$field_3241.id]}

	^rem{Тестовый комментарий: field_3243 field_3244 (field_3245 field_3246, field_1209 field_3247, field_1209 field_3248)}
	^field_2722.menu{
		^if(!^field_3031.contains[$field_2722.field_674] && !^field_3242.contains[$field_2722.field_674] &&
			^int:sql{select count(*) from field_1975.field_1805 where field_674 = '^taint[sql][$field_2722.field_674]'}){
			^void:sql{
				insert into field_2182
				set field_2159 = ^item.id.format[%.field_3081], field_2175 = '^taint[sql][$field_2722.field_674]', field_3220 = 1
			}
		}
	}

	^rem{Тестовый комментарий: field_3229 field_3249 field_3219, field_3250 field_3251 field_2988 field_92 field_2636}
	$field_3252[^table::create{field_674}]
	^field_2722.menu{^field_3252.append{$field_2722.field_674}}
	^field_3241.menu{
		^if(!^field_3252.locate[field_674;$field_3241.field_2175]){
			^void:sql{delete from field_2182 where id = ^field_3241.id.int(0)}
		}
	}
}

$field_2950[^hash::create[]]
^json.field_3011.foreach[;name]{
	$name[^name.trim[]]
	$field_661[^field_3253[$name]]
	^if(def $field_661){$field_2950.[$field_661][$name]}
}
^field_2101{
	^rem{Тестовый комментарий: field_1395 field_107 field_3254/field_3255, field_3184 field_3256 field_92 field_3257, field_3258 field_3259 TestType_3260}
	$field_3261[^table::sql{
		select id, field_3220, field_2180, field_2165,
			field_2190, field_2195, field_2196
		from field_2182
		where field_2159 = ^item.id.format[%.field_3081] and field_2175 is null
	}]
	$field_3262[^field_3263[$field_3261]]
	$field_3264[^hash::create[]]
	$field_3265[^hash::create[]]
	$field_3266[^hash::create[]]
	$field_3267[^table::create{id}]
	^field_3262.foreach[;field_3108]{
		$line[$field_3108.field_1874]
		^if(!def $line){$line[$field_3108.name]}
		$field_661[^field_3253[$line]]
		$field_3108.field_3268[$field_661]
		^if(def $field_661){$field_3264.[$field_661][]}
		^if($field_3108.field_3220 && $field_3108.field_2190 && def $field_661){
			$field_3265.[$field_3108.field_2190][]
			^if(^field_2950.contains[$field_661]){$field_3266.[$field_3108.field_2190][]}
		}
	}
	^field_3262.foreach[;field_3108]{
		^continue(!$field_3108.field_3220)
		$remove(def $field_3108.field_3268 && !^field_2950.contains[$field_3108.field_3268])
		^if($field_3108.field_2190){
			^rem{Тестовый комментарий: field_3201 field_3269 field_3270 field_3271 TestType_3260 — field_3272/field_3229 field_3273 field_3274}
			$remove(^field_3265.contains[$field_3108.field_2190] &&
				!^field_3266.contains[$field_3108.field_2190])
		}
		^if($remove){
			^field_3267.append{^field_3108.id.int(0)}
		}
	}
	^if($field_3267){
		^void:sql{
			delete from field_2182
			where field_2159 = ^item.id.format[%.field_3081] and field_3220 = 1 and field_2175 is null
				and id in (^field_3267.menu{$field_3267.id}[,])
		}
	}
	^rem{Тестовый комментарий: field_3275 field_3276 field_3277 id, field_2453 field_116 field_3209 TestType_3260}
	^field_2950.foreach[field_661;name]{
		^if(!^field_3264.contains[$field_661]){
			^field_3278[^item.id.format[%.field_3081];$name]
		}
	}
}

^rem{Тестовый комментарий: field_3279 field_3280 (field_697) — field_3281 + field_3282 field_1214 field_3020}
^json.field_2388.foreach[;pid]{
	$pid[^pid.trim[]]
	^if(def $pid && $pid ne ''){
		^field_2101{
			$list[^table::sql{
				select uid from field_3020
				where field_2130 in (^item.items.foreach[;m]{'^taint[sql][$m.uuid]'}[,])
					and field_697 = '^taint[sql][$pid]'
			}]
		}
		^if($list){
			^TestApi:field_47[https://test.com;
				$.field_2372[^list.menu{$list.uid}[,]]
			]
			^field_2101{
				^void:sql{delete from field_3020 where uid in (^list.menu{'^taint[sql][$list.uid]'}[,])}
			}
		}
	}
}

^rem{Тестовый комментарий: field_3283 field_3280 (field_1874) — field_3153 field_3154 field_3155 field_116 field_3284 field_3020}
^json.field_3207.foreach[;field_1874]{
	$field_1874[^field_1874.trim[]]
	$field_1874[^field_1874.lower[]]
	^if(def $field_1874 && $field_1874 ne ''){
		$field_3170[
			$.field_1874[$field_1874]
			$.items[^hash::create[]]
		]
		^item.items.foreach[;m]{
			^m.files.foreach[;f]{
				^if(^field_3171[$f.field_2141]){
					$field_3170.items.[$m.uuid][
						$.uid[^math:uuid[]]
						$.name[$item.name]
						$.field_3172[$item.field_2132]
						$.field_2146[$f.id]
						$.field_2159[$m.uuid]
						$.field_1791[$m.field_2136]
						$.field_690[$m.field_690]
					]
				}
			}
		}
		$data[
			$.field_686(false)
		]
		^try{
			$data[^TestApi:field_47[https://test.com;;^json:string[$field_3170]]]
		}{
			$field_46.field_348(true)
		}
		^if($data.field_686){
			^data.field_1892.foreach[;field_1805]{
				^field_3170.items.foreach[;m]{
					^field_2101{
						^void:sql{insert into field_3020 set
							uid = '^taint[sql][$m.uid]',
							dt = now(),
							field_2130 = '^taint[sql][$m.field_2159]',
							field_2146 = '^taint[sql][$m.field_2146]',
							field_674 = '^taint[sql][$MAIN:test_user]',
							field_3033 = '^taint[sql][$field_1805.name]',
							field_697 = '^taint[sql][$field_1805.id]'
						}
					}
				}
			}
		}
	}
}

^if(^json.contains[definitions]){
	^save_sections[$item;$json]
}
$result[$.field_686(true)]


@field_3253[line][locals]
$field_3285[^field_3286[$line]]
$field_661[$field_3285.field_1874]
^if(!def $field_661){$field_661[^field_3287[$line]]}
^if(^field_661.pos[@] >= 0){$field_661[^field_661.lower[]]}
$result[$field_661]


@field_3278[field_2159;line][locals]
$field_3285[^field_3286[$line]]
$field_1874[$field_3285.field_1874]
^if(!def $field_1874){$field_1874[^field_3287[$line]]}
^void:sql{
	insert into field_2182
	set field_2159 = $field_2159, field_2165 = '^taint[sql][$field_1874]', field_3220 = 1
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3295[]
$result[$.field_686(false) $.field_3296(false)]
^if(!$can_edit){^return[$.field_687[field_2988 field_2872]]}
$item[^field_3200[$form:uid]]
^if(!$item){^return[$.field_687[field_2988 field_2872]]}

$field_3297[
	$.field_3141[$env:REMOTE_ADDR]
	$.field_3142[$env:HTTP_USER_AGENT]
	$.field_674[$test_user]
]

^item.items.foreach[;v]{
	^v.files.foreach[;field_2062]{
		$src[^field_2379[${field_2062.id}.${field_2062.field_2141};1]]
		^if(-f $src){
			^file:delete[$src]
		}
	}
}

^field_2101{
	^void:sql{
		update field_1785
		set field_2320 = 1,
			field_3298 = '^taint[sql][^json:string[$field_3297]]'
		where id = ^item.id.format[%.field_3081]
	}
}
$result[$.field_686(true) $.field_3296(true)]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3321[]
$result[$.field_686(false)]
^if(!$can_edit && !$TestType_2886.field_2895){^return[$.field_687[field_2988 field_2872]]}

$name[^form:name.trim[]]
$date[^form:date.trim[]]
^if(!def $name || $name eq ''){^return[$.field_687[field_3322 field_3037]]}
^if(!def $date || $date eq ''){^return[$.field_687[field_3322 field_3323]]}

^if(def $form:file && def $form:file.name){
	$field_3324[^file:justext[$form:file.name]]
	$field_3324[^field_3324.lower[]]
	$field_3325(^field_3192[$field_3324])
	^if(!$field_3325){
		^return[$.field_687[field_90 .$field_3324 field_1209 field_3326, field_3327: field_2401, field_3048, field_3049, field_3050, field_3051, field_3053, field_3054, field_2847, field_3055, field_3056]]
	}
	$field_3328(^form:file.size.int(0))
	^if($field_3328 > 1284){
		^return[$.field_687[field_2410 field_3251 1004 TestType_3329]]
	}
}

$uuid[^math:uuid[]]
$md5[^math:md5[${uuid}field_600^math:uuid[]]]

^rem{Тестовый комментарий: field_3330 id field_92 field_3331 field_3311–field_3312 (field_3313 field_3251 field_3332)}
$field_2088(^eval(^math:random(1285) + 1286))
^field_2101{
	^while(^int:sql{select count(*) from field_1785 where id = '$field_2088'}){
		$field_2088(^eval(^math:random(1285) + 1286))
	}
}

^rem{Тестовый комментарий: field_2410 field_3018: field_3272 field_92 /files/{md5[0]}/{md5}.{TestType_3333}}
$field_3334(0)
^if(def $form:file && def $form:file.name){
	$field_3335[$form:file.name]
	$field_3336(^form:file.size.int(0))
	$field_3337[^file:justext[$field_3335]]
	$field_3338[^field_3337.upper[]]
	$field_3339[^md5.left(1)]
	^try{
		^form:file.save[binary;/files/${field_3339}/${md5}.${field_3338}]
		$field_3334(1)
	}{
		^rem{Тестовый комментарий: field_92 field_3340 field_3341 field_3342 field_3231 field_3343 — field_2412 field_3117 field_3344 field_3345}
		$field_3334(0)
	}
}

^field_2101{
	^void:sql{
		INSERT INTO field_1785 SET
			field_2132 = '^taint[sql][$uuid]',
			uuid = '^taint[sql][$md5]',
			id = '$field_2088',
			field_2135 = '^taint[sql][$name]',
			field_2136 = '^taint[sql][$date]',
			field_690 = 30,
			field_2138 = 0,
			field_2156 = 'field_2579'
			^if(def $form:field_2276 && $form:field_2276 ne '' && $form:field_2276 ne '0'){
				, field_2269 = '^taint[sql][$form:field_2276]'
			}
	}

	^rem{Тестовый комментарий: field_2410 — field_92 field_2129 (field_3346 field_120 field_2130 = field_1785.uuid)}
	^if($field_3334){
		^void:sql{
			INSERT INTO field_2129 SET
				id = '^taint[sql][$md5]',
				field_2130 = '^taint[sql][$md5]',
				field_2139 = '^taint[sql][$date]',
				field_2140 = '^taint[sql][$date]',
				field_2141 = '^taint[sql][$field_3338]',
				field_2142 = '$field_3336',
				field_2147 = TestType_2150()
		}
	}

	^rem{Тестовый комментарий: field_3347 — field_3348 field_64}
	^void:sql{
		INSERT INTO field_2182 SET field_2159 = $field_2088, field_2175 = '^taint[sql][$test_user]', field_2176 = 1
	}

	^rem{Тестовый комментарий: field_3240 (field_2964 field_2237 field_3309), field_3349 field_3350 field_3351}
	^if(def $form:field_1892 && $form:field_1892 ne ''){
		$field_3352[^form:field_1892.split[,]]
		^field_3352.menu{
			$field_674[^field_3352.field_759.trim[]]
			^if(def $field_674 && $field_674 ne '' && $field_674 ne $test_user &&
				^int:sql{select count(*) from field_1975.field_1805 where field_674 = '^taint[sql][$field_674]'}){
				^void:sql{insert into field_2182 set field_2159 = $field_2088, field_2175 = '^taint[sql][$field_674]', field_3220 = 1}
			}
		}
	}

	^rem{Тестовый комментарий: field_3353 field_2642 (field_3276 field_2237 \n) — field_109 field_2180}
	^if(def $form:field_3011 && $form:field_3011 ne ''){
		$field_3354[^form:field_3011.split[^#0A]]
		^field_3354.menu{
			$field_3355[^field_3354.field_759.trim[]]
			^if(def $field_3355 && $field_3355 ne ''){
				^field_3278[$field_2088;$field_3355]
			}
		}
	}
}

$result[$.field_686(true) $.uid[$uuid]]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий

# Тестовый комментарий
# Тестовый комментарий
@field_3380[text][locals;body]
$body[^taint[as-is][$text]]
$result[$.field_686(false) $.field_687[$body]]
^if(!def $body || $body eq ''){^return[$result]}
^try{
	$result[^json:parse[$body]]
}{
	$result[$.field_686(false) $.field_687[$body]]
	$field_46.field_348(true)
}

# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3392[session][field_674;field_677]
$field_674[$TestType_2886.field_674]
^if(!def $field_674 || $field_674 eq ''){
	$field_677[field_3393]
}{
	$field_677[^field_674.match[[^^field_3394-]][g]{-}]
}
^if(!def $field_677 || $field_677 eq ''){$field_677[field_3393]}
$result[${field_677}-${session}]


# Тестовый комментарий
@field_3401[][field_3402;field_2833;session;uid;field_2372;data;f]
$result[$.field_686(false)]

$field_3402[^hash::create[]]
^if(def $request:body && $request:body ne ''){
	$field_3402[^field_3380[$request:body]]
}

$field_2833[^if(def $field_3402.field_2833 && $field_3402.field_2833 ne ''){$field_3402.field_2833}{$form:field_2833}]

^if(!def $field_2833 || $field_2833 eq ''){^return[$result]}

$session[^if(def $field_3402.session && $field_3402.session ne ''){$field_3402.session}{$form:session}]
^if(!def $session || $session eq ''){$session[^math:uuid[]]}
$session[^field_3392[$session]]

$uid[^if(def $field_3402.uid && $field_3402.uid ne ''){$field_3402.uid}{$form:uid}]
$field_2372[^if(def $field_3402.field_2372 && $field_3402.field_2372 ne ''){$field_3402.field_2372}{$form:field_2372}]

$data[
	$.user_id[field_3403]
	$.field_3404[$field_2833]
	^if(def $uid && $uid ne ''){
		$.field_3369[$uid]
	}(def $field_2372 && $field_2372 ne ''){
		$.field_3370[^field_2372.split[,][a]]
	}
]
$f[^curl:load[
	$.field_24[https://field_2570.field_1859.field_1205/field_3360/field_3405/${session}/field_3406]
	$.field_49[field_56]
	$.field_51[field_57#field_58]
	$.field_34(1)
	$.field_29[^json:string[$data]]
	$.field_39(5)
	$.field_38(false)
]]
$result[^field_3380[$f.text]]


# Тестовый комментарий
@field_3408[]
$result[$.field_686(false)]
^if(!def $form:field_3397){^return[$result]}

$f[^curl:load[
	$.field_24[https://field_2570.field_1859.field_1205/field_3360/field_3409/${form:field_3397}]
	$.field_49[field_56]
	$.field_51[field_57#field_58]
	$.field_39(5)
	$.field_38(false)
]]
$result[^field_3380[$f.text]]


# Тестовый комментарий
@field_3413[]
$result[$.field_686(false)]
^if(!def $form:session){^return[$result]}
$session[^field_3392[$form:session]]

$f[^curl:load[
	$.field_24[https://field_2570.field_1859.field_1205/field_3360/field_3405/${session}/field_3414]
	$.field_49[field_56]
	$.field_51[field_57#field_58]
	$.field_39(5)
	$.field_38(false)
]]
$result[^field_3380[$f.text]]


# Тестовый комментарий
@field_3418[]
$result[$.field_686(false)]
$field_3402[^json:parse[^taint[as-is][$request:body]]]
^if(!def $field_3402.field_3397){^return[$result]}

$f[^curl:load[
	$.field_24[https://field_2570.field_1859.field_1205/field_3360/tasks/${field_3402.field_3397}/field_3419]
	$.field_49[field_56]
	$.field_51[field_57#field_58]
	$.field_34(1)
	$.field_29[^json:string[$field_3402]]
	$.field_39(5)
	$.field_38(false)
]]
$result[^field_3380[$f.text]]


# Тестовый комментарий
@field_3083[field_2289][locals]
^if(!$field_2289 || !def $field_2289.id){^return[]}
$result[
	$.id($field_2289.id)
	$.name[$field_2289.name]
	$.href[https://field_2289.field_1859.field_1205/field_2273/$field_2289.id]
]


# Тестовый комментарий
# Тестовый комментарий
@field_3086[item][locals]
$result[^hash::create[]]
^field_2101{
	$field_2949[^table::sql{
		select distinct td.id, td.title
		from
			field_2182 AS m,
			field_2703 AS td
		where
			m.field_2159 = $item.id
			AND m.field_2205 > 0
			AND td.id = m.field_2205
		order by td.title
	}]
}
^field_2949.menu{
	$result.[^result._count[]][
		$.id($field_2949.id)
		$.name[$field_2949.title]
		$.href[https://field_848.field_1859.field_1205/field_1891/$field_2949.id]
	]
}


# Тестовый комментарий
# Тестовый комментарий
@field_3085[item][locals]
$result[
	$.list[^hash::create[]]
	$.field_3015(0)
]
^if(!$item.field_2269){^return[$result]}

^field_2101{
	$field_2179[^table::sql{
		select
			SQL_CALC_FOUND_ROWS
			r.field_2132, r.field_2135, r.field_2136, r.field_2075, r.field_2156
		from
			field_1785 AS r
		where
			r.field_2269 = ^item.field_2269.int(0)
			AND r.id != $item.id
			AND r.field_2320 = 0
			AND r.field_690 > 0
			AND (
				($TestType_2886.field_2900)
				^if($TestType_2886.field_2895){OR r.field_2373 = 1 OR r.field_2177 = 1}{OR r.field_2373 = 1}
			)
			AND r.id in (
				select field_2159 from field_2182
				where field_2175 = '$test_user' and field_3220 = 0
			)
		order by r.field_2136 DESC
		LIMIT 3
	}]
	$result.field_3015(^int:sql{SELECT FOUND_ROWS()})
}

^field_2179.menu{
	$result.list.[^result.list._count[]][
		$.field_2132[$field_2179.field_2132]
		$.name[$field_2179.field_2135]
		$.field_2136[^date::create[$field_2179.field_2136].sql-string[]]
		^rem{Тестовый комментарий: field_3432: field_2988 field_2075 → TestType_3433 (field_1797), field_3158 field_1971}
		$.type[^if($field_2179.field_2156 eq 'field_2579'){field_2579}(!def $field_2179.field_2075){field_1797}{field_1971}]
	]
}


# Тестовый комментарий
# Тестовый комментарий
@field_3009[users;field_2447;type][locals]
$field_3031[^hash::create[]]
^users.foreach[k;v]{
	^continue($v.field_2566)
	^if($v.type eq $type){
		$field_3031.[^field_3031._count[]][^field_3437[$v]]
	}
}
$field_2579[^hash::create[]]
^if($field_2447 is 'hash'){
	^field_2447.foreach[k;v]{
		^continue($v.field_2566)
		^if($v.type eq $type){
			$field_2579.[^field_2579._count[]][^field_3437[$v]]
		}
	}
}
$result[
	$.field_3031[$field_3031]
	$.field_2579[$field_2579]
]

# Тестовый комментарий
@field_3437[v][locals]
$result[
	$.name[$v.name]
	$.field_2176($v.field_2176)
	^if(def $v.field_1874){$.field_1874[$v.field_1874]}
	^if(def $v.href){$.href[$v.href]}
	^rem{Тестовый комментарий: field_3246 + field_697 field_3442 (field_697 field_3443 — field_3444)}
	^if(def $v.field_2175){$.field_674[$v.field_2175]}
	^if(def $v.field_2175 && def $v.field_697){$.field_697[$v.field_697]}
]


# Тестовый комментарий
# Тестовый комментарий
@field_3112[src][locals]
^if(!-f $src){^return[]}
$f[^file::load[text;$src]]
$json[^json:parse[^taint[as-is][$f.text]]]
$text[$json.field_2854]
^if(!def $text || $text eq ''){^return[]}
$result[^text.match[\n][g]{<br />}]


# Тестовый комментарий
# Тестовый комментарий
@field_3113[src][locals]
^if(!-f $src){^return[]}
$f[^file::load[text;$src]]
$json[^json:parse[^taint[as-is][$f.text]]]
$text[$json.field_98.field_98]
^if(!def $text || $text eq ''){^return[]}
$result[^text.match[\n][g]{<br />}]


# Тестовый комментарий
@field_3066[src][locals]
$result[^hash::create[]]
^if(!-f $src){^return[$result]}
$f[^file::load[text;$src]]
$json[^json:parse[^taint[as-is][$f.text]]]
^json.field_2392.foreach[;v]{
	$result.[^result._count[]][
		$.field_607[$v.field_3456]
		$.field_2820[^v.name.trim[]]
		$.text[$v.text]
	]
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@save_sections[item;json][locals]
# Проверка корневого списка
# Проверка ключей хеша
$item.name
$TestReport[^TestReport::create[$item.sourcePath]]
# Проверка свойств объекта
$TestReport.hasSections
