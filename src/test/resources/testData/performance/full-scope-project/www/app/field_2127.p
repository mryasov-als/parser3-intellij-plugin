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
@get_user_items[field_1949][locals]
^if(!($field_1949 is 'hash')){$field_1949[^hash::create[]]}
^if(!def $field_1949.field_674){$field_1949.field_674[$test_user]}
$field_1760[^field_2879[$field_1949.field_674]]

$field_629(^form:field_629.int(0))
^if($field_629 < 1){$field_629(1)}
$limit($TestType_3466)
$offset(($field_629 - 1) * $limit)

$field_3472[$form:tables.field_3473]
$field_751[^table::create{id}]
^if($field_3472){
	^field_3472.menu{
		^field_751.append{$field_3472.field}
	}
}

^rem{Тестовый комментарий: field_3474 field_1214 field_3004: field_123 id/field_3475 field_2237 field_3309}
$field_3476[^field_3477[$form:field_3476]]
$field_3478[^field_3477[$form:field_3478]]
$field_3479[^field_3480[$form:field_3479]]

$result[^get_items[
	$field_1949
	$.sql[$field_1760.field_2900]
	$.offset($offset)
	$.limit($limit)
	$.field_3481[^switch[$form:field_3481]{
		^case[field_2135]{field_2135}
		^case[users]{users}
		^case[field_3011]{field_3011}
		^case[field_2841]{field_2841}
		^case[DEFAULT]{field_2136}
	}]
	$.field_3482[^if($form:field_3482 eq 'asc'){asc}{desc}]
	$.field_2193[
		$.field_751[$field_751]
		$.field_2359[$form:field_3483]
		$.text[^form:field_3484.trim[]]
		^if($field_3476){$.field_3476[$field_3476]}
		^if($field_3478){$.field_3478[$field_3478]}
		^if($field_3479){$.field_3479[$field_3479]}
		^rem{Тестовый комментарий: field_3485 field_3486 field_64 (TestType_3305): field_1388 / field_1355}
		^if(def $form:field_3487 && $form:field_3487 ne ''){$.field_3487[^form:field_3487.trim[]]}
		^if(def $form:field_3488 && $form:field_3488 ne ''){$.field_3488[^form:field_3488.trim[]]}
		^if($form:field_2158 eq '0' || $form:field_2158 eq '1'){
			$.field_2158($form:field_2158)
		}
	]
]]
$result.limit($limit)


# Тестовый комментарий
@field_3477[s][locals]
$result[^table::create{id}]
^if(!def $s){^return[$result]}
$field_3493[^s.split[,]]
^field_3493.menu{
	$v(^field_3493.field_759.int(0))
	^if($v){^result.append{$v}}
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3480[s][locals;field_3504]
$result[^table::create{field_674}]
^if(!def $s){^return[$result]}
$field_3504[^hash::create[]]
$field_3493[^s.split[,]]
^field_3493.menu{
	$v[^field_3493.field_759.trim[]]
	^if(def $v && !^field_3504.contains[$v]){
		$field_3504.[$v](1)
		^result.append{$v}
	}
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@get_item[field_1949][locals]
$result[^hash::create[]]
$data[^get_user_items[$field_1949]]

^if(def $field_1949.field_2132){
	^data.list.foreach[;v]{
		^if($v.field_2132 eq $field_1949.field_2132){
			$result[$v]
		}
	}
	^if(!$result && $data.list){
		^rem{Тестовый комментарий: field_2628 field_2618 field_3506 field_3028, field_3507 field_1210 field_3175 field_104 field_3508 TestType_308}
		$f[^data.list.at[first]]
		^if($field_1949.field_2799){
			$field_1949.field_2132[$f.field_2132]
			$result[^get_item[$field_1949]]
			^return[$result]
		}{
			$response:location[./?uid=$f.field_2132]
			$response:status(1287)
		}
	}
}

^if($field_1949.id){
	^data.list.foreach[;v]{
		^if($v.id == $field_1949.id){
			$result[$v]
		}
	}
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2216[sql][locals]
$data[^get_items[
	$.sql[$sql]
	$.limit(10)
	$.offset(0)
]]
$result[^data.list.at[first]]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@get_items[field_1949][locals]
$field_87[^hash::create[]]
$result[
	$.field_3015(0)
	$.list[$field_87]
]
$uid[^table::sql{
	select
		id
	from
		field_1785 AS r
	where
		(
			($field_1949.sql)
			^if(!$field_1949.field_2375){
				OR (
					field_2373 = 1
					^if($TestType_2886.field_2895){OR field_2177 = 1}
				)
			}
		)
		AND field_2320 = 0
		^if(def $field_1949.field_2132){
			AND field_2132 = '$field_1949.field_2132'
		}
		^if(def $field_1949.id){
			AND id = '$field_1949.id'
		}
		^if($field_1949.field_2193.field_751){
			^field_1949.field_2193.field_751.menu{
				$field_3522[^table::sql{select field_2159 from field_3523 where field_3524  = ^field_1949.field_2193.field_751.id.int(0)}]
				AND id in (^field_3522.menu{$field_3522.field_2159}[,])
			}
		}
		^if(def $field_1949.field_2193.field_2359){
			AND field_2341 = '$field_1949.field_2193.field_2359'
		}
		^if(^field_1949.field_2193.contains[field_2158]){
			AND field_2186 = $field_1949.field_2193.field_2158
		}
		^if(def $field_1949.field_2193.text){
			$field_3522[^table::sql{
				SELECT
					id
				FROM
					field_1785
				WHERE
					field_2135 like '%${field_1949.field_2193.text}%'
			}]
			^field_3522.join[^table::sql{
				SELECT
					field_2159 AS id
				FROM
					field_2182
				WHERE
					field_2175 is null AND
					(
						field_2195 like '%${field_1949.field_2193.text}%'
						OR field_2196 like '%${field_1949.field_2193.text}%'
						OR field_2180 like '%${field_1949.field_2193.text}%'
						OR field_2165 like '%${field_1949.field_2193.text}%'
					)
			}]
			^field_3522.join[^table::sql{
				SELECT
					m.field_2159 AS id
				FROM
					field_2182 AS m,
					field_1975.field_1805 AS p
				WHERE
					m.field_2175 = p.field_674 AND
					(
						p.field_682 like '%${field_1949.field_2193.text}%'
						OR p.field_2621 like '%${field_1949.field_2193.text}%'
						OR p.field_1874 like '%${field_1949.field_2193.text}%'
						OR concat(p.field_682, ' ', p.field_2621) like '%${field_1949.field_2193.text}%'
						OR concat(p.field_2621, ' ', p.field_682) like '%${field_1949.field_2193.text}%'
					)
			}]

			^if(!$field_3522){
				^field_3522.append{0}
			}
			AND id in (^field_3522.menu{$field_3522.id}[,])
		}
		^rem{Тестовый комментарий: field_3293 field_120 field_3525 (field_3526 — TestType_3527 field_2237 IN)}
		^if($field_1949.field_2193.field_3476){
			AND field_2269 in (^field_1949.field_2193.field_3476.menu{^field_1949.field_2193.field_3476.id.int(0)}[,])
		}
		^rem{Тестовый комментарий: field_3293 field_120 field_3528: field_3036 field_3529 field_2558 field_104 field_3530 field_1214 field_2702}
		^if($field_1949.field_2193.field_3478){
			AND id in (
				select field_2159 from field_2182
				where field_2205 in (^field_1949.field_2193.field_3478.menu{^field_1949.field_2193.field_3478.id.int(0)}[,])
			)
		}
		^rem{Тестовый комментарий: field_3293 field_120 field_3531: TestType_3069 — field_3036 field_3532 TestType_3533 field_3534.
		     group by + having: field_2333 field_3535 field_3536 field_3475 field_64
		     field_3537 field_3538 field_104 field_3539 field_3534}
		^if($field_1949.field_2193.field_3479){
			AND id in (
				select field_2159 from field_2182
				where field_2175 in (^field_1949.field_2193.field_3479.menu{'^taint[sql][$field_1949.field_2193.field_3479.field_674]'}[,])
				group by field_2159
				having count(distinct field_2175) = ^field_1949.field_2193.field_3479.count[]
			)
		}
		^rem{Тестовый комментарий: field_3485 field_3486 field_64 field_120 field_2136}
		^if(def $field_1949.field_2193.field_3487){
			AND field_2136 >= '^taint[sql][$field_1949.field_2193.field_3487] 00:00:00'
		}
		^if(def $field_1949.field_2193.field_3488){
			AND field_2136 <= '^taint[sql][$field_1949.field_2193.field_3488] 23:59:59'
		}
		AND field_690 > 0
}]

^if($uid){
	$all[^table::sql{
		select
			SQL_CALC_FOUND_ROWS
			field_2132, field_2208, id, uuid, field_2135, field_2136, field_2075, field_690, field_2138, field_2156, field_2269, field_2341, field_2439, field_2436, field_2542
		from
			field_1785
		where
			id in (^uid.menu{$uid.id}[,])
			AND field_690 > 0
		order
			by ^switch[$field_1949.field_3481]{
				^case[field_2135]{TRIM(field_2135)}
				^case[users]{
					^rem{Тестовый комментарий: field_3540 field_3541 field_2663 (field_2175)}
					(select count(*) from field_2182 field_3542 where field_3542.field_2159 = field_1785.id and field_3542.field_2175 is not null)
				}
				^case[field_3011]{
					^rem{Тестовый комментарий: field_3540 field_3543 field_2462 (field_1216 field_3544, field_3258 field_681)}
					(select count(*) from field_2182 field_3542 where field_3542.field_2159 = field_1785.id and field_3542.field_2175 is null)
				}
				^case[field_2841]{
					^rem{Тестовый комментарий: field_3540 field_3017 field_104 field_3545 field_1219 field_3018 (field_3020 field_120 uuid field_64)}
					(select count(distinct field_1364.field_697) from field_3020 field_1364 where field_1364.field_2130 = field_1785.uuid)
				}
				^case[DEFAULT]{field_2136}
			} ^if($field_1949.field_3482 eq 'asc'){ASC}{DESC}
		LIMIT $field_1949.offset, $field_1949.limit
	}]
	$result.field_3015(^int:sql{SELECT FOUND_ROWS()})
	^rem{Тестовый комментарий: field_3469 field_1360 field_3546 field_3512 — field_2295 field_2988, field_3547 field_3548 field_712}
	^if(!$all){^return[$result]}
	$files[^table::sql{select field_2208, id, field_2130, field_2139, field_2140, field_2141, field_2144, field_2343 from field_2129 where field_2130 in (^all.menu{'$all.uuid'}[,]) and field_2342 = 0 order by field_2139}]
	$users[^table::sql{
		SELECT
			m.id, if (m.field_2175 is not null,1,0) AS field_3549, m.field_2176, m.field_2159, m.field_3220, m.field_2453,
			m.field_2175, m.field_2190, m.field_2195, m.field_2196, m.field_2180, m.field_2165,
			p.field_682, p.field_2621, p.field_697
		FROM
			field_2182 AS m
			LEFT JOIN field_1975.field_1805 AS p ON p.field_674 = m.field_2175
		WHERE
			m.field_2159 in (^all.menu{$all.id}[,])
		ORDER BY
			m.field_2176 DESC, field_3549 desc, field_2621, field_682
	}]
	$field_3550[^hash::create[]]
	$field_3551[^hash::create[]]
	$field_782[^users.columns[]]
	^users.menu{
		$h[$field_3550]
		^if($users.field_3220){
			$h[$field_3551]
		}
		^if(!^h.contains[$users.field_2159]){
			$h.[$users.field_2159][^table::create{^field_782.menu{$field_782.field_331}[	]}]
		}
		^h.[$users.field_2159].append[
			^field_782.menu{
				$.[$field_782.field_331][$users.[$field_782.field_331]]
			}
		]
	}
	$field_3552[^table::sql{select field_2159, field_3524 from field_3523 where field_2159 in (^all.menu{$all.id}[,])}]
	^rem{Тестовый комментарий: field_3553 field_78 field_79 (TestType_2712) field_120 field_3554 field_3018 — field_1214 field_2709 field_120 field_2208}
	$field_3555[^table::sql{
		SELECT s.field_2714, s.field_2715, p.field_682, p.field_2621, p.field_697
		FROM field_2709 AS s
			LEFT JOIN field_1975.field_1805 AS p ON p.field_674 = s.field_2715
		WHERE
			s.field_2714 in (^all.menu{$all.field_2208}[,])
			AND s.field_2715 is not null AND s.field_2715 != ''
	}]
	$field_3556[^hash::create[]]
	^field_3555.menu{
		$field_3557[$field_3555.field_682 $field_3555.field_2621]
		$field_3557[^field_3557.trim[]]
		^if(!def $field_3557 || $field_3557 eq ''){$field_3557[$field_3555.field_2715]}
		$field_3556.[$field_3555.field_2714][
			$.field_674[$field_3555.field_2715]
			$.name[$field_3557]
			$.href[https://field_2726.field_1859.field_1205/$field_3555.field_2715]
			$.field_697[$field_3555.field_697]
		]
	}
	^all.menu{
		^if(!^field_87.contains[$all.id]){
			$field_2174[$field_3550.[$all.id]]
			$field_3558[$field_3551.[$all.id]]
			^if(!($field_2174 is 'table')){$field_2174[^table::create{^field_782.menu{$field_782.field_331}[	]}]}
			^if(!($field_3558 is 'table')){$field_3558[^table::create{^field_782.menu{$field_782.field_331}[	]}]}
			$field_2600(!def $all.field_2075)
			$field_2844[
				$.field_2208($all.field_2208)
				$.id($all.id)
				$.name[$all.field_2135]
				$.field_2600($field_2600)
				$.field_2132[$all.field_2132]
				$.field_2156[$all.field_2156]
				$.items[^hash::create[]]
				$.field_3559(^field_2174.locate[field_2175;$TestType_2886.field_674] || ^field_3558.locate[field_2175;$TestType_2886.field_674])
				$.users[^field_3263[$field_2174]]
				$.field_2447[^field_3263[$field_3558]]
				^if(^field_3556.contains[$all.field_2208]){
					$.field_2710[$field_3556.[$all.field_2208]]
				}
				$.field_2341[$all.field_2341]
				$.field_2439[$all.field_2439]
				$.field_2436[$all.field_2436]
				$.field_2542[$all.field_2542]
				^if($all.field_2269){
					$.field_2269($all.field_2269)
				}
			]

			$field_2844.field_2222[TestType_2246.]
			^field_2844.users.foreach[;v]{
				^if($v.field_2176){$field_2844.field_2222[$field_2844.field_2222 $v.name]}
			}
			^if(^field_2844.users._count[] > 1){
				$field_2844.field_2222[$field_2844.field_2222 ->]
			}
			^field_2844.users.foreach[;v]{
				^if(!$v.field_2176){$field_2844.field_2222[$field_2844.field_2222 $v.name,]}
			}
			$field_2844.field_2222[^field_2844.field_2222.trim[end;,]]
			$field_2844.field_2464[^field_2844.users.foreach[k;v]{^if(def $v.href){<a href="$v.href">$v.name</a>;$v.name}}[, ]]
			$field_2844.field_3560[^field_2844.field_2447.foreach[k;v]{^if(def $v.href){<a href="$v.href">$v.name</a>;$v.name}}[, ]]
			$field_2844.field_2217[$field_2844.name<br />^#0Ahttps://reports.field_1859.field_1205/item/$field_2844.field_2132<br />^#0ATestType_2465: $field_2844.field_2464]
			$field_751[^field_3552.select($field_3552.field_2159 == $all.id)]
			$field_2844.field_751[^hash::create[]]
			^field_751.menu{
				$field_2844.field_751.[$field_751.field_3524][$TestType_3465.[$field_751.field_3524].name]
			}
			$field_2844.field_3006(0)
			$field_87.[$all.id][$field_2844]
		}
		$m[$field_87.[$all.id].items]
		^field_87.[$all.id].field_3006.inc($all.field_690)
		$f[^files.select($files.field_2130 eq $all.uuid)]
		$field_3561[^f.hash(^f.offset[])]
		$field_2531(false)
		$field_3007(false)
		$field_2529(false)
		^field_3561.foreach[;v]{
			^if($field_2844.field_2600){
				$field_2846[^math:md5[$v.field_2130]]
				$v.field_2378[/files/json/field_2360/^field_2846.left(1)/${field_2846}.json.p]
				$v.field_2531(-f $v.field_2378)
				$v.field_3562[/files/json/field_2417/^field_2846.left(1)/${field_2846}.json.p]
				$v.field_3563(-f $v.field_3562)
				$v.field_2377[/files/json/field_2532/^field_2846.left(1)/${field_2846}.json.p]
			}{
				$v.field_2376[/files/json/field_2360/^v.field_2343.left(1)/${v.field_2343}.json.p]
				$v.field_2377[/files/json/field_2532/^v.field_2343.left(1)/${v.field_2343}.json.p]
				$v.field_3564(def $v.field_2343 && -f $v.field_2376)
				$v.field_3565(def $v.field_2343 && -f '/files/json/field_2359/^v.field_2343.left(1)/${v.field_2343}.json.p')
				$v.field_2531($v.field_3564 || -f '/../data/field_3566/${v.id}field_3567.json')
				$v.field_3007($v.field_3565 || -f '/../data/field_3566/${v.id}field_2352.json')
			}
			$field_2856[^math:md5[$v.id]]
			$v.sourcePath[/files/json/field_2556/^field_2856.left(1)/${field_2856}.json]
			^if(^v.field_2377.pos[//.json] > -1){
				$v.field_2377[/files/json/field_2532/^field_2856.left(1)/${field_2856}.json.p]
			}
			$v.field_2529(-f $v.field_2377)
			$v.field_2431(-f $v.sourcePath)
			$v.field_2531($v.field_2531 || $v.field_2431)
			$v.field_2600($field_2844.field_2600)

			^if($v.field_2531){$field_87.[$all.id].field_2531(true)}
			^if($v.field_3007){$field_87.[$all.id].field_3007(true)}
			^if($v.field_2529){$field_87.[$all.id].field_2529(true)}
		}
		$m.[^m._count[]][
			$.uuid[$all.uuid]
			$.field_2136[^date::create[$all.field_2136]]
			$.field_690($all.field_690)
			$.field_2436[$all.field_2436]
			$.field_691[^field_3568($all.field_690)]
			$.field_2138($all.field_2138)
			$.files[$field_3561]
		]
	}
}
^field_87.foreach[;v]{
	$v.field_2222[$v.field_2222 ^field_3568($v.field_3006)]
	$v.items[^field_3569[$v.items]]
}

# Тестовый комментарий
^field_87.foreach[k;v]{
	^v.users.foreach[;field_2062]{
		^if($field_2062.field_2176){
			$v.field_2168[$field_2062.field_2175]
			^break[]
		}
	}
}

# Тестовый комментарий
^field_87.foreach[k;v]{
	$v.field_3008($can_edit || $v.field_2168 eq $test_user || ($TestType_2886.field_2899 && ^TestType_2886.field_2899.users.contains[$v.field_2168])  || ($TestType_2886.field_2899 && $v.field_3559))
}

# Тестовый комментарий
$field_3570[^table::create{id}]
^field_87.foreach[k;v]{
	^if($v.field_2269 && !^field_3570.locate[id;$v.field_2269]){
		^field_3570.append{$v.field_2269}
	}
}
^if($field_3570){
	^field_2272{
		$field_3571[^hash::sql{select id, id, name from field_2273 where id in (^field_3570.menu{$field_3570.id}[,])}]
	}
	^field_87.foreach[k;v]{
		^if($v.field_2269){
			$v.field_2289[$field_3571.[$v.field_2269]]
		}
	}
}

# Тестовый комментарий
^field_87.foreach[;v]{
	^if($v.field_2529 && !def $v.field_2439){
		^field_3572[$v]
	}
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3568[field_690][locals]
$hour(^math:floor($field_690 / 60))
$minute($field_690 - $hour * 60)
$result[^if($hour){$hour field_3574. }$minute field_3575.]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2379[src;field_3577]
$result[/files/^src.mid(0;1)/$src]
^if(def $field_3577 && !-f $result){
	$result[/files/field_3578/^src.mid(0;1)/$src]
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
@field_3263[data][locals]
$data[^data.hash(^data.offset[])]
$field_3504[^hash::create[]]
^data.foreach[k;v]{
	^if(def $v.field_2175){
		$v.type[field_2840]
		$v.href[https://field_2726.field_1859.field_1205/$v.field_2175]
		$v.name[$v.field_682 $v.field_2621]
		$field_661[field_3589:$v.field_2175]
	}($v.field_2190){
		^rem{Тестовый комментарий: field_3590 field_1214 TestType_673 — field_1217 field_3587 field_79 field_64;
		     «field_3024 field_96 field_3017» field_3591 field_3592 field_1214 field_3020}
		$v.type[field_56]
		$v.href[https://field_848.field_1859.field_1205/field_1805/$v.field_2190]
		$v.name[$v.field_2195]
		^if(def $v.field_2196){$v.field_1874[$v.field_2196]}
		$field_661[field_2191:$v.field_2190]
	}(def $v.field_2180){
		$v.type[field_56]
		^rem{Тестовый комментарий: field_3593 field_3594 field_1874 field_3595 "TestType_2981 <mail@x>" — field_3596 field_92 field_3597 field_3598}
		$field_3285[^field_3286[$v.field_2180]]
		$v.name[$field_3285.name]
		^if(def $field_3285.field_1874){$v.field_1874[$field_3285.field_1874]}(def $v.field_2165){$v.field_1874[^field_3287[$v.field_2165]]}
		$field_661[field_3057:^if(def $v.field_1874){$v.field_1874}{$v.name}]
	}(def $v.field_2165){
		$v.type[field_56]
		$field_3285[^field_3286[$v.field_2165]]
		$v.name[$field_3285.name]
		$v.field_1874[^if(def $field_3285.field_1874){$field_3285.field_1874}{^field_3287[$v.field_2165]}]
		$field_661[field_3057:$v.field_1874]
	}{
		$field_661[]
	}

	^rem{Тестовый комментарий: field_3599 (field_3188 field_107 field_3600 field_2673 field_3601) — field_3602 field_1210 field_3603}
	^if(def $field_661 && ^field_3504.contains[$field_661]){
		$v.field_2566(true)
		^continue[]
	}
	^if(def $field_661){$field_3504.[$field_661][]}

	^rem{Тестовый комментарий: field_91 field_3581 field_120 field_3604 field_2988 field_116 field_3605 field_3606 field_104 field_1874 — field_1209 field_3237 field_1874 field_92 field_103}
	^if(def $v.field_1874 && $v.name eq $v.field_1874){
		^v.delete[field_1874]
	}

	^if($v.field_2176){
		$v.field_2176(true)
	}
}
$result[$data]


# Тестовый комментарий
# Тестовый комментарий
@field_3286[s][locals]
$s[^s.trim[]]
^if(^s.pos[<] >= 0){
	$field_3493[^s.split[<;field_1695]]
	$name[^field_3287[^field_3493.0.trim[]]]
	$field_1874[^field_3287[^field_3493.1.trim[field_1858; >]]]
	^rem{Тестовый комментарий: field_91 field_3581 field_2988 (field_3612 field_3595 "<mail>"), field_3060 field_3613 field_1874 field_109 field_2720}
	^if(!def $name || $name eq ''){$name[$field_1874]}
	$result[
		$.name[$name]
		$.field_1874[$field_1874]
	]
}{
	$result[$.name[^field_3287[$s]]]
}

# Тестовый комментарий
# Тестовый комментарий
@field_3287[s][locals]
$result[^s.trim[( )<>^#20]]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3569[data][locals]
$result[^hash::create[]]
^data.foreach[k;v]{
	^if(^v.files._count[] <= 3){
		$result.[^result._count[]][$v]
	}{
		$field_3625[^field_3626[$v]]
		^field_3625.foreach[;field_2062]{
			$result.[^result._count[]][$field_2062]
		}
	}
}

@field_3626[data][locals]
$result[
	$.0[$data]
]
$field_3627(0)
^data.files.foreach[k;v]{
	^if($v.field_2141 eq 'TestType_2823'){
		^field_3627.inc[]
	}
}
^if($field_3627 < 2){^return[$result]}

$result[^hash::create[]]
$field_847[^table::create{field_43	end}]

^data.files.foreach[k;v]{
	^if($v.field_2141 eq 'TestType_2823' && !^field_847.locate[field_43;$v.field_2139]){
		^field_847.append{$v.field_2139	$v.field_2140}
	}
}

^field_847.menu{
	$field_2159[${data.uuid}field_3628^result._count[]]
	$items[^hash::create[]]
	^data.files.foreach[k;v]{
		^if($v.field_2139 eq '$field_847.field_43'){
			$v.field_2130[$field_2159]
			$items.[^items._count[]][$v]
		}
	}
	$field_3629[^date::create[$field_847.field_43]]
	$field_3630[^date::create[$field_847.end]]
	$field_690(^math:round((^field_3630.unix-timestamp[] - ^field_3629.unix-timestamp[]) / 60))
	$result.[^result._count[]][
		$.uuid[$field_2159]
		$.field_2136[^date::create[$field_847.field_43]]
		$.field_690($field_690)
		$.field_2138(^items._count[])
		$.field_691[^field_3568($field_690)]
		$.files[$items]
	]
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_3572[data][locals]
$text[]
$dt[]
^data.items.foreach[;v]{
	^v.files.foreach[;field_2062]{
		^if($field_2062.field_2529){
			^if(!def $dt){
				$info[^file::stat[$field_2062.field_2377]]
				$dt[^info.cdate.sql-string[]]
			}
			$f[^file::load[text;$field_2062.field_2377]]
			$json[^json:parse[^taint[as-is][$f.text]]]
			$text[$text^#0A$json.field_2854]
		}
	}
}
$text[^text.trim[]]
^if(def $dt && def $text){
	^void:sql{update field_1785 set field_2439 = '$dt', field_2211 = '$text' where field_2132 = '$data.field_2132'}
}
