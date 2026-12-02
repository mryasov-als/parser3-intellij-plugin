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
@field_2879[field_674][locals]
^if(!def $field_674){$field_674[$test_user]}

^if(^TestType_2887.field_1892.contains[$field_674]){
	$result[$TestType_2887.field_1892.[$field_674]]
	^return[$result]
}

$field_1760[^hash::sql{select field_697, field_697, field_682, field_2621, field_1874, field_674 from field_1975.field_1805 where field_674 = '$field_674'}]
$field_1760[^field_1760.at[first]]
$field_1760.field_2893(^TestType_2885.contains[$field_674])
^if(!$field_1760.field_2893){
	$field_2894[^table::sql{select field_2001 from field_1975.field_1999 where field_2000 = $field_1760.field_697 and field_2002 = 1272}]
	$field_1760.field_2895(^field_2894.locate[field_2001;1280])
	^rem{Тестовый комментарий: field_2896}
	^if(^field_2894.locate[field_2001;1281]){
		$field_2897[^field_2880[]]

		^field_2894.menu{
			^if(^field_2897.contains[$field_2894.field_2001]){
				$field_1760.field_2898[$field_2894.field_2001]
				$field_1760.field_2899[
					$.id[$field_2894.field_2001]
					$.name[$field_2897.[$field_2894.field_2001].name]
					$.users[^hash::sql{
						select
							p.field_674,
							p.field_674,
							o.field_2000 AS field_697
						from
							field_1975.field_1999 AS o,
							field_1975.field_1805 AS p
						where
							o.field_2001 = $field_2894.field_2001
							AND o.field_2002 = 1272
							AND p.field_697 = o.field_2000
					}[$.distinct(true)]]
				]

			}
		}
	}
}

^if($field_1760.field_2893){
	$field_1760.field_2900[1]
}{
	$field_1760.field_2900[id in (0)]
	^if($field_1760.field_2899){
		$field_2179[^table::sql{select field_2159 AS id from field_2182 where field_2175 in (^field_1760.field_2899.users.foreach[;v]{'$v.field_674'}[,])}]
	}{
		$field_2179[^table::sql{select field_2159 AS id from field_2182 where field_2175 = '$field_674'}]
	}
	^if($field_2179){
		$field_1760.field_2901[$field_2179]
		$field_1760.field_2900[id in (^field_2179.menu{$field_2179.id}[,])]
	}
}

$TestType_2887.field_1892.[$field_1760.field_674][$field_1760]
$result[$field_1760]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2880[][locals]
$result[^hash::sql{
	SELECT
		c.field_1879, c.field_1879 AS id, c.name
	FROM
		field_1975.field_1880 AS c,
		field_1975.field_1999 AS o
	WHERE
		o.field_2000 = c.field_1879
		AND o.field_2001 = 1282
}]


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2881[field_674][locals]
$result[
	$.type[field_2853]
]
$u[^field_2879[$field_674]]
# Тестовый комментарий
^if(!$u.field_2893 && ^int:sql{select count(*) from field_1975.field_1999 where field_2000 = $u.field_697 and field_2001 = 1283 and field_2002 = 1272}){
	$u.field_2893(true)
}
^if($u.field_2893){^return[$result]}
$result[
	$.type[field_1244]
	$.field_697[$u.field_697]
	$.field_674[$u.field_674]
	$.name[$u.field_682 $u.field_2621]
]

^if($u.field_2899){
	^connect[$MAIN:TestType_2362.field_2367]{
		$group[^field_1961:field_2010[$u.field_697]]
	}
	$result[
		$.type[field_756]
		$.field_2898[$u.field_2898]
		$.name[$group.name]
		$.users[$u.field_2899.users]
	]
}


# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
@field_2882[field_2914;field_674]
$field_1760[^field_2879[$field_674]]
^if(!$field_1760.field_2893){
	$r[^get_item[$.id[$form:id]]]
	$field_2915[^table::create{field_1874}]
	$field_2916[^table::create{id}]
	^r.users.foreach[k;v]{
		^if(def $v.field_2165){
			^field_2915.append{$v.field_2165}
		}
	}
	^if($field_2915){
		^field_2272{
			$field_2916[^table::sql{select id from users where field_1874 in (^field_2915.menu{'$field_2915.field_1874'}[,])}]
		}
	}

	^if(!$field_2916){
		^field_2917{
			^if($field_1760.field_2899){
				$field_2916[^table::sql{select field_2595 AS id from field_2918 where field_674 in (^field_1760.field_2899.users.foreach[;v]{'$v.field_674'}[,])}]
			}{
				$field_2919(^int:sql{select field_2595 from field_2918 where field_674 = '$field_1760.field_674'})
				^field_2916.append{$field_2919}
			}
		}
	}
	^field_2272{
		$field_2273[^table::sql{
			SELECT
				p.id, p.name
			FROM
				field_2274 AS u,
				field_2273 AS p
			WHERE
				u.user_id in (^field_2916.menu{$field_2916.id}[,])
				AND p.id = u.field_2276
				AND (p.field_2920 = 0 or p.id = ^field_2914.int(0))
			GROUP BY p.id
			ORDER BY p.id desc
		}]
	}
}{
	^field_2272{
		$field_2273[^table::sql{
			SELECT
				p.id, p.name
			FROM
				field_2273 AS p
			WHERE
				(p.field_2920 = 0 or p.id = ^field_2914.int(0))
			ORDER BY p.id desc
		}]
	}
}
$result[$field_2273]
